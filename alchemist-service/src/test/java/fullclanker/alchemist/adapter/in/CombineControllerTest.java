package fullclanker.alchemist.adapter.in;

import jakarta.validation.ConstraintViolationException;
import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.Credentials;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.exception.AiServiceUnavailableException;
import fullclanker.alchemist.domain.exception.ItemGenerationException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.port.in.CreateUser;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@Transactional
class CombineControllerTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private ItemRepository items;

	@Autowired
	private RecipeRepository recipes;

	@Autowired
	private CreateUser createUser;

	@MockitoBean
	private ItemGenerator generator;

	@Test
	void knownPairReturnsCombineResult() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = items.saveAndFlush(new Item("steam", "🌫️", Set.of()));
		recipes.saveAndFlush(new Recipe(fire, water, steam));

		var response = assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"fire","b":"water"}
						"""))
				.hasStatusOk()
				.bodyJson();

		response.extractingPath("$.item.name").isEqualTo("steam");
		response.extractingPath("$.newForUser").isEqualTo(true);
		response.extractingPath("$.firstDiscovery").isEqualTo(false);
		response.extractingPath("$").asMap().containsOnlyKeys("item", "newForUser", "firstDiscovery");
		verifyNoInteractions(generator);
	}

	@Test
	void newItemNamesItsDiscovererAsStored() {
		createUser.create(new Credentials("MixedCase", TestPlayer.PASSWORD), Role.USER);
		when(generator.generate("fire", "water", List.of())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas")));

		assertThat(mvc.post().uri("/combine")
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth("mixedcase"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"fire","b":"water"}
						"""))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$.item.discoveredBy").isEqualTo("MixedCase");
	}

	@Test
	void unknownItemReturnsNotFoundProblem() {
		var response = assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"unknown","b":"fire"}
						"""))
				.hasStatus(404)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
				.bodyJson();

		response.extractingPath("$.detail").isEqualTo("Unknown item: unknown");
	}

	@Test
	void itemOutsideTheCollectionReturnsNotFoundWithoutCallingTheAi() {
		items.saveAndFlush(new Item("lava", "🌋", Set.of()));

		var response = assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"lava","b":"fire"}
						"""))
				.hasStatus(404)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
				.bodyJson();

		response.extractingPath("$.detail").isEqualTo("Unknown item: lava");
		verifyNoInteractions(generator);
	}

	@Test
	void resultJoinsTheLoggedInUsersCollectionOnly() {
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		Item steam = items.saveAndFlush(new Item("steam", "🌫️", Set.of()));
		recipes.saveAndFlush(new Recipe(fire, water, steam));
		String other = TestPlayer.basicAuth(TestPlayer.OTHER_USERNAME);

		assertThat(mvc.post().uri("/combine")
				.header(HttpHeaders.AUTHORIZATION, other)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"fire","b":"water"}
						"""))
				.hasStatusOk();

		assertThat(mvc.get().uri("/items").header(HttpHeaders.AUTHORIZATION, other))
				.bodyJson()
				.extractingPath("$[*].name").asArray().contains("steam");
		assertThat(mvc.get().uri("/items"))
				.bodyJson()
				.extractingPath("$[*].name").asArray().doesNotContain("steam");
	}

	@Test
	void repeatedAiFailureReturnsBadGatewayProblem() {
		ConstraintViolationException cause = new ConstraintViolationException(Set.of());
		when(generator.generate(any(), any(), any()))
				.thenThrow(new ItemGenerationException("AI returned an invalid item", cause));

		var response = assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"fire","b":"water"}
						"""))
				.hasStatus(502)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
				.bodyJson();

		response.extractingPath("$.status").isEqualTo(502);
		verify(generator).generate("fire", "water", List.of());
	}

	@Test
	void unavailableAiServiceReturnsServiceUnavailableProblem() {
		when(generator.generate(any(), any(), any())).thenThrow(new AiServiceUnavailableException(
				"AI service is unavailable for fire + water, try again later", new RuntimeException("refused")));

		var response = assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"fire","b":"water"}
						"""))
				.hasStatus(503)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
				.bodyJson();

		response.extractingPath("$.detail").isEqualTo("AI service is unavailable for fire + water, try again later");
	}

	@Test
	void missingFieldReturnsBadRequestProblem() {
		assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"fire"}
						"""))
				.hasStatus(400)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void blankFieldReturnsBadRequestProblem() {
		assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":" ","b":"water"}
						"""))
				.hasStatus(400)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void tooLongFieldReturnsBadRequestProblem() {
		String tooLong = "a".repeat(51);

		assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"%s","b":"water"}
						""".formatted(tooLong)))
				.hasStatus(400)
				.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
	}

	@Test
	void badRequestNamesEachInvalidFieldWithItsRule() {
		assertThat(mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"%s","b":" "}
						""".formatted("x".repeat(51))))
				.hasStatus(400)
				.bodyJson()
				.extractingPath("$.detail")
				.isEqualTo("a: size must be between 0 and 50; b: must not be blank");
	}

	@Test
	void badRequestIsInEnglishWhateverTheClientLanguage() {
		assertThat(mvc.post().uri("/combine")
				.header(HttpHeaders.ACCEPT_LANGUAGE, "de")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":" ","b":"water"}
						"""))
				.hasStatus(400)
				.bodyJson()
				.extractingPath("$.detail")
				.isEqualTo("a: must not be blank");
	}

	@Test
	void nextCombineOfADeletedPairAsksTheAiAgain() {
		createUser.create(new Credentials("boss", TestPlayer.PASSWORD), Role.ADMIN);
		Item fire = items.findByNameIgnoreCase("fire").orElseThrow();
		Item water = items.findByNameIgnoreCase("water").orElseThrow();
		when(generator.generate("fire", "water", List.of()))
				.thenReturn(new GeneratedItem("Steam", "💨", List.of("gas")))
				.thenReturn(new GeneratedItem("Mist", "🌫️", List.of("weather")));

		assertThat(combineFireAndWater()).hasStatusOk().bodyJson().extractingPath("$.item.name").isEqualTo("Steam");
		Recipe deleted = recipes.findByItemA_IdAndItemB_Id(fire.getId(), water.getId()).orElseThrow();

		assertThat(mvc.delete().uri("/recipes/{id}", deleted.getId())
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth("boss")))
				.hasStatus(204);

		var again = assertThat(combineFireAndWater()).hasStatusOk().bodyJson();
		again.extractingPath("$.item.name").isEqualTo("Mist");
		again.extractingPath("$.firstDiscovery").isEqualTo(true);
		verify(generator, times(2)).generate("fire", "water", List.of());
		assertThat(recipes.findByItemA_IdAndItemB_Id(fire.getId(), water.getId()).orElseThrow().getResult().getName())
				.isEqualTo("Mist");
		assertThat(mvc.get().uri("/items"))
				.bodyJson()
				.extractingPath("$[*].name").asArray().contains("Steam", "Mist");
	}

	private MockMvcTester.MockMvcRequestBuilder combineFireAndWater() {
		return mvc.post().uri("/combine")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"a":"fire","b":"water"}
						""");
	}

}
