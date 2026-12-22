package fullclanker.ai.controller;

import fullclanker.ai.dto.GeneratedItem;
import fullclanker.ai.exception.ItemGenerationException;
import fullclanker.ai.service.ChatClientItemGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@WebMvcTest(GenerateController.class)
class GenerateControllerTest {

	@Autowired
	private MockMvcTester mvc;

	@MockitoBean
	private ChatClientItemGenerator generator;

	@Test
	void validPairReturnsTheItem() {
		when(generator.generate("laser", "sword", List.of()))
				.thenReturn(new GeneratedItem("Laser Blade", "⚔️", List.of("energy", "weapon")));

		var response = assertThat(post("""
				{"a":"laser","b":"sword"}
				"""))
				.hasStatusOk()
				.bodyJson();

		response.extractingPath("$.name").isEqualTo("Laser Blade");
		response.extractingPath("$.emoji").isEqualTo("⚔️");
		response.extractingPath("$.tags").asArray().containsExactly("energy", "weapon");
	}

	@Test
	void namesAtTheLimitAreAccepted() {
		String a = "a".repeat(50);
		String b = "b".repeat(50);
		when(generator.generate(a, b, List.of())).thenReturn(new GeneratedItem("Long", "📏", List.of("long")));

		assertThat(post("""
				{"a":"%s","b":"%s"}
				""".formatted(a, b)))
				.hasStatusOk();
	}

	@Test
	void similarNamesReachTheGeneratorInOrder() {
		when(generator.generate("fire", "water", List.of("Water Vapor", "Hot Spring")))
				.thenReturn(new GeneratedItem("Water Vapor", "💨", List.of("gas", "water")));

		assertThat(post("""
				{"a":"fire","b":"water","similar":["Water Vapor","Hot Spring"]}
				"""))
				.hasStatusOk()
				.bodyJson().extractingPath("$.name").isEqualTo("Water Vapor");
	}

	@Test
	void similarNamesAtTheLimitsAreAccepted() {
		List<String> similar = Collections.nCopies(5, "s".repeat(50));
		when(generator.generate("fire", "water", similar))
				.thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "water")));

		assertThat(post("""
				{"a":"fire","b":"water","similar":["%s"]}
				""".formatted(String.join("\",\"", similar))))
				.hasStatusOk()
				.bodyJson().extractingPath("$.name").isEqualTo("Steam");
	}

	@ParameterizedTest
	@ValueSource(strings = {"null", "[]"})
	void nullOrEmptySimilarStillReturnsTheItem(String similar) {
		when(generator.generate("fire", "water", List.of()))
				.thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "water")));

		assertThat(post("""
				{"a":"fire","b":"water","similar":%s}
				""".formatted(similar)))
				.hasStatusOk()
				.bodyJson().extractingPath("$.name").isEqualTo("Steam");
	}

	@Test
	void generatorFailureReturnsBadGatewayWithOurMessageOnly() {
		when(generator.generate("laser", "sword", List.of())).thenThrow(new ItemGenerationException(
				"AI call failed for laser + sword", new RuntimeException("provider secret details")));

		var result = assertThat(post("""
				{"a":"laser","b":"sword"}
				"""))
				.hasStatus(502)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);

		result.bodyJson().extractingPath("$.detail").isEqualTo("AI call failed for laser + sword");
		result.bodyText().doesNotContain("provider secret details");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("badRequests")
	void badRequestReturnsBadRequestProblem(String rule, String body, String detail) {
		assertThat(post(body))
				.hasStatus(400)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
				.bodyJson().extractingPath("$.detail").isEqualTo(detail);
		verifyNoInteractions(generator);
	}

	static Stream<Arguments> badRequests() {
		String invalidFields = "Request fields must be valid";
		String invalidJson = "Request body must be valid JSON";
		return Stream.of(
				Arguments.of("missing a", """
						{"b":"sword"}
						""", invalidFields),
				Arguments.of("missing b", """
						{"a":"laser"}
						""", invalidFields),
				Arguments.of("null a", """
						{"a":null,"b":"sword"}
						""", invalidFields),
				Arguments.of("blank a", """
						{"a":" ","b":"sword"}
						""", invalidFields),
				Arguments.of("blank b", """
						{"a":"laser","b":" "}
						""", invalidFields),
				Arguments.of("object instead of text", """
						{"a":{},"b":"sword"}
						""", invalidJson),
				Arguments.of("a over 50 chars", """
						{"a":"%s","b":"sword"}
						""".formatted("a".repeat(51)), invalidFields),
				Arguments.of("b over 50 chars", """
						{"a":"laser","b":"%s"}
						""".formatted("b".repeat(51)), invalidFields),
				Arguments.of("6 similar names", """
						{"a":"fire","b":"water","similar":["Steam","Mist","Fog","Cloud","Geyser","Hot Spring"]}
						""", invalidFields),
				Arguments.of("blank similar name", """
						{"a":"fire","b":"water","similar":["Water Vapor"," "]}
						""", invalidFields),
				Arguments.of("similar name over 50 chars", """
						{"a":"fire","b":"water","similar":["%s"]}
						""".formatted("s".repeat(51)), invalidFields),
				Arguments.of("null similar name", """
						{"a":"fire","b":"water","similar":["Water Vapor",null]}
						""", invalidFields),
				Arguments.of("empty body", "", invalidJson),
				Arguments.of("invalid JSON", "{\"a\":", invalidJson));
	}

	private MockMvcTester.MockMvcRequestBuilder post(String body) {
		return mvc.post().uri("/generate").contentType(MediaType.APPLICATION_JSON).content(body);
	}

}
