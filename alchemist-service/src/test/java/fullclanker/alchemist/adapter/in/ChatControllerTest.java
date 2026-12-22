package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.exception.ItemGenerationException;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.part.OpaquePayload;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@Transactional
class ChatControllerTest {

	/** The timestamp that starts each log record. */
	private static final Pattern LOG_RECORD_START = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T");

	@Autowired
	private MockMvcTester mvc;

	@MockitoBean
	private ChatModel chatModel;

	@MockitoBean
	private ItemGenerator generator;

	@Autowired
	private FindChatHistory findHistory;

	@Value("${spring.ai.tools.limits.max-total-tool-calls}")
	private int toolCallCap;

	/** Like the real models' options, so the chat client attaches the tools and the tool context. */
	@BeforeEach
	void modelAcceptsTools() {
		when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
	}

	@Test
	void messageOf300CharactersAfterTrimmingReachesTheModelTrimmed() {
		replies(text("The four elements await you."));

		assertThat(chat("{\"message\":\"  " + "a".repeat(300) + "  \"}")).hasStatusOk();
		assertThat(prompt().getUserMessage().getText()).isEqualTo("a".repeat(300));
	}

	@Test
	void messageOf301CharactersReturnsBadRequest() {
		assertThat(chat("{\"message\":\"" + "a".repeat(301) + "\"}"))
				.hasStatus(400).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		verify(chatModel, never()).call(any(Prompt.class));
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"message\":\"   \"}", "{}", "{\"message\":[\"hi\"]}", "{\"message\":\"hi\",\"tone\":{}}", "not json"})
	void blankMissingOrMalformedBodyReturnsBadRequest(String body) {
		assertThat(chat(body)).hasStatus(400).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		verify(chatModel, never()).call(any(Prompt.class));
	}

	@Test
	void nonJsonContentTypeReturnsUnsupportedMediaType() {
		assertThat(mvc.post().uri("/chat").contentType(MediaType.TEXT_PLAIN).content("hi")).hasStatus(415);
	}

	@ParameterizedTest
	@CsvSource({"FRIENDLY, FRIENDLY", "friendly, FRIENDLY", "SERIOUS, SERIOUS", "Serious, SERIOUS",
			"WIZARD, WIZARD", "' wIzArD ', WIZARD"})
	void toneReachesTheSystemPrompt(String tone, String expected) {
		replies(text("Hello, alchemist!"));

		assertThat(chat("{\"message\":\"hi\",\"tone\":\"" + tone + "\"}")).hasStatusOk();
		assertThat(prompt().getSystemMessage().getText()).contains("Answer in the " + expected + " tone");
	}

	@ParameterizedTest
	@ValueSource(strings = {"{\"message\":\"hi\"}", "{\"message\":\"hi\",\"tone\":null}"})
	void missingToneIsFriendly(String body) {
		replies(text("Hello, alchemist!"));

		assertThat(chat(body)).hasStatusOk();
		assertThat(prompt().getSystemMessage().getText()).contains("Answer in the FRIENDLY tone");
	}

	@ParameterizedTest
	@CsvSource({"player, player", "PLAYER, player", "other, other"})
	void storedUsernameReachesTheSystemPrompt(String login, String stored) {
		replies(text("Hello, alchemist!"));

		assertThat(chatAs(login, "{\"message\":\"hi\"}")).hasStatusOk();
		assertThat(prompt().getSystemMessage().getText()).contains("The player's username is " + stored + ".");
	}

	@ParameterizedTest
	@ValueSource(strings = {"pirate", ""})
	void unknownToneReturnsBadRequestNamingTheTones(String tone) {
		assertThat(chat("{\"message\":\"hi\",\"tone\":\"" + tone + "\"}"))
				.hasStatus(400)
				.bodyJson().extractingPath("$.detail").isEqualTo("Tone must be friendly, serious or wizard");
		verify(chatModel, never()).call(any(Prompt.class));
	}

	@Test
	void combineToolCallPutsItsResultInCombined() {
		when(generator.generate("fire", "water", List.of())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));
		replies(toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}"), text("Fire meets water: you made Steam!"));

		var body = assertThat(chat("{\"message\":\"combine fire and water\"}")).hasStatusOk().bodyJson();

		body.extractingPath("$.reply").isEqualTo("Fire meets water: you made Steam!");
		body.extractingPath("$.combined").asArray().hasSize(1);
		body.extractingPath("$.combined[0].item.name").isEqualTo("Steam");
		body.extractingPath("$.combined[0].newForUser").isEqualTo(true);
		body.extractingPath("$.combined[0].firstDiscovery").isEqualTo(true);
	}

	@Test
	void replyWithoutToolCallHasEmptyCombined() {
		replies(text("Combine any two items you own to discover new ones."));

		var body = assertThat(chat("{\"message\":\"how does this game work?\"}")).hasStatusOk().bodyJson();

		body.extractingPath("$.reply").isEqualTo("Combine any two items you own to discover new ones.");
		body.extractingPath("$.combined").asArray().isEmpty();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void failedCombineHasEmptyCombinedButIsLoggedAsRun(CapturedOutput output) {
		when(generator.generate("fire", "water", List.of())).thenThrow(new ItemGenerationException("AI call failed for fire + water"));
		replies(toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}"),
				text("The fire and water fizzled out, try again later."));

		var body = assertThat(chat("{\"message\":\"combine fire and water\"}")).hasStatusOk().bodyJson();

		body.extractingPath("$.reply").isEqualTo("The fire and water fizzled out, try again later.");
		body.extractingPath("$.combined").asArray().isEmpty();
		assertThat(output.getOut()).contains("toolCalls=1, refusedToolCalls=0, combineRan=true, outcome=ok");
	}

	@ParameterizedTest
	@ValueSource(strings = {"MAX_TOKENS", "max_tokens"})
	@ExtendWith(OutputCaptureExtension.class)
	void replyCutOffByTheOutputTokenCapIsReturnedWithAWarning(String finishReason, CapturedOutput output) {
		Generation cutOff = new Generation(text("Fire and water make Steam, and Steam with"),
				ChatGenerationMetadata.builder().finishReason(finishReason).build());
		when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(cutOff)));

		assertThat(chat("{\"message\":\"what can I make?\"}"))
				.hasStatusOk()
				.bodyJson().extractingPath("$.reply").isEqualTo("Fire and water make Steam, and Steam with");
		assertThat(output.getOut())
				.contains("Chat reply hit the output token cap (finishReason=" + finishReason + ")")
				.doesNotContain("Fire and water make Steam");
	}

	@Test
	void modelFailureReturnsBadGatewayProblemWithoutRetrying() {
		when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException("Failed to generate content"));

		var body = assertThat(chat("{\"message\":\"what can I make with fire?\"}"))
				.hasStatus(502).hasContentType(MediaType.APPLICATION_PROBLEM_JSON).bodyJson();

		body.extractingPath("$.detail").isEqualTo("Chat model failed, try again later");
		body.extractingPath("$.combined").asArray().isEmpty();
		verify(chatModel).call(any(Prompt.class));
	}

	@Test
	void modelFailureAfterACombineStillReturnsTheCombine() {
		when(generator.generate("fire", "water", List.of())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));
		when(chatModel.call(any(Prompt.class)))
				.thenReturn(response(toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}")))
				.thenThrow(new RuntimeException("Failed to generate content"));

		var body = assertThat(chat("{\"message\":\"combine fire and water\"}"))
				.hasStatus(502).hasContentType(MediaType.APPLICATION_PROBLEM_JSON).bodyJson();

		body.extractingPath("$.detail").isEqualTo("Chat model failed, try again later");
		body.extractingPath("$.combined").asArray().hasSize(1);
		body.extractingPath("$.combined[0].item.name").isEqualTo("Steam");
		body.extractingPath("$.combined[0].newForUser").isEqualTo(true);
		verify(chatModel, times(2)).call(any(Prompt.class));
	}

	@ParameterizedTest
	@MethodSource("thinkingParts")
	void thinkingIsNeitherReturnedNorRemembered(ReasoningPart thinking) {
		replies(AssistantMessage.builder().part(thinking).part(TextPart.of("Hello, alchemist!")).build());

		assertThat(chat("{\"message\":\"hi\"}"))
				.hasStatusOk().bodyJson().extractingPath("$.reply").isEqualTo("Hello, alchemist!");
		assertThat(storedTexts(TestPlayer.USERNAME)).containsExactly("hi", "Hello, alchemist!");
	}

	static Stream<ReasoningPart> thinkingParts() {
		return Stream.of(
				ReasoningPart.of("Let me think about fire..."),
				new ReasoningPart("", null, new OpaquePayload("anthropic", "signature", "sig-1"), Map.of()),
				new ReasoningPart(null, null, new OpaquePayload("anthropic", "redacted_thinking", "redacted-1"), Map.of()));
	}

	@Test
	void replySplitAcrossGenerationsIsReturnedWhole() {
		when(chatModel.call(any(Prompt.class)))
				.thenReturn(new ChatResponse(List.of(new Generation(text("Fire and water ")), new Generation(text("make steam.")))));

		assertThat(chat("{\"message\":\"what makes steam?\"}"))
				.hasStatusOk().bodyJson().extractingPath("$.reply").isEqualTo("Fire and water make steam.");
	}

	@Test
	void emptyModelReplyReturnsBadGatewayProblem() {
		replies(text(""));

		var body = assertThat(chat("{\"message\":\"what can I make with fire?\"}")).hasStatus(502).bodyJson();

		body.extractingPath("$.detail").isEqualTo("Chat model returned no reply, try again later");
		body.extractingPath("$.combined").asArray().isEmpty();
	}

	@Test
	void replyWithOnlyThinkingReturnsBadGatewayAndStoresNothing() {
		replies(AssistantMessage.builder().part(ReasoningPart.of("Let me think about fire...")).build());

		assertThat(chat("{\"message\":\"hi\"}"))
				.hasStatus(502).bodyJson().extractingPath("$.detail").isEqualTo("Chat model returned no reply, try again later");
		assertThat(storedTexts(TestPlayer.USERNAME)).isEmpty();
	}

	@Test
	void unexpectedToolFailureIsNotReportedAsAModelFailure() {
		when(generator.generate("fire", "water", List.of())).thenThrow(new IllegalStateException("unexpected"));
		replies(toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}"), text("unused"));

		assertThat(chat("{\"message\":\"combine fire and water\"}"))
				.hasStatus(500).hasContentType(MediaType.APPLICATION_PROBLEM_JSON)
				.bodyJson().extractingPath("$.detail").isEqualTo("Chat failed, try again later");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void toolFailureIsLoggedAsAnErrorWithTheToolsMessage(CapturedOutput output) {
		when(generator.generate("fire", "water", List.of())).thenThrow(new IllegalStateException("unexpected"));
		replies(toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}"), text("unused"));

		assertThat(chat("{\"message\":\"combine fire and water\"}")).hasStatus(500);

		List<String> logged = loggedRecord(output, "Chat tool failed");
		assertThat(logged.getFirst()).contains(" ERROR ");
		assertThat(logged.get(1)).endsWith(": unexpected");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void modelFailureIsLoggedAsAWarningWithTheModelsException(CapturedOutput output) {
		when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException("Failed to generate content"));

		assertThat(chat("{\"message\":\"what can I make with fire?\"}")).hasStatus(502);

		List<String> logged = loggedRecord(output, "Chat failed");
		assertThat(logged.getFirst()).contains(" WARN ");
		assertThat(logged.get(1)).endsWith(": Chat model failed, try again later");
		assertThat(logged).contains("Caused by: java.lang.RuntimeException: Failed to generate content");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void modelThatKeepsCallingToolsIsStoppedWithBadGateway(CapturedOutput output) {
		replies(toolCall("list_items", "{}"));

		var body = assertThat(chat("{\"message\":\"what do I have?\"}")).hasStatus(502).bodyJson();

		body.extractingPath("$.detail").isEqualTo("Chat model made too many tool calls, try again later");
		body.extractingPath("$.combined").asArray().isEmpty();
		verify(chatModel, times(9)).call(any(Prompt.class));
		assertThat(output.getOut()).contains("toolCalls=5, refusedToolCalls=3, combineRan=false, outcome=failed");
	}

	@Test
	void springAisToolCallCapLeavesRoomForOurLimit() {
		assertThat(toolCallCap).isGreaterThan(ChatTurn.MAX_TOOL_CALLS);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void messageIsLoggedWithItsMetadataButNotItsText(CapturedOutput output) {
		when(generator.generate("fire", "water", List.of())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));
		replies(toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}"), text("Fire meets water: you made Steam!"));

		assertThat(chat("{\"message\":\"please combine fire and water\",\"tone\":\"wizard\"}")).hasStatusOk();

		assertThat(output.getOut())
				.contains("Chat message from player (tone=WIZARD, toolCalls=1, refusedToolCalls=0, combineRan=true, outcome=ok, duration=")
				.doesNotContain("please combine fire and water")
				.doesNotContain("Fire meets water");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void failedMessageIsLoggedToo(CapturedOutput output) {
		when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException("Failed to generate content"));

		assertThat(chat("{\"message\":\"what can I make with fire?\"}")).hasStatus(502);

		assertThat(output.getOut())
				.contains("Chat message from player (tone=FRIENDLY, toolCalls=0, refusedToolCalls=0, combineRan=false, outcome=failed, duration=")
				.doesNotContain("what can I make with fire?");
	}

	@Test
	void secondMessageSendsTheFirstExchangeBeforeTheNewMessage() {
		replies(text("Try fire + water."), text("Steam can make clouds."));
		assertThat(chat("{\"message\":\"  what can I make with fire?  \"}")).hasStatusOk();

		assertThat(chat("{\"message\":\"and with steam?\"}")).hasStatusOk();

		assertThat(sentAfterTheSystemPrompt())
				.extracting(Message::getMessageType, Message::getText)
				.containsExactly(
						tuple(MessageType.USER, "what can I make with fire?"),
						tuple(MessageType.ASSISTANT, "Try fire + water."),
						tuple(MessageType.USER, "and with steam?"));
	}

	@Test
	void past20MessagesOnlyTheLast20AreStoredAndSent() {
		replies(text("ok"));
		for (int i = 1; i <= 12; i++) {
			assertThat(chat("{\"message\":\"m" + i + "\"}")).hasStatusOk();
		}

		List<String> sentBefore12 = List.of("m2", "ok", "m3", "ok", "m4", "ok", "m5", "ok", "m6", "ok",
				"m7", "ok", "m8", "ok", "m9", "ok", "m10", "ok", "m11", "ok", "m12");
		assertThat(sentAfterTheSystemPrompt()).extracting(Message::getText).isEqualTo(sentBefore12);
		assertThat(storedTexts(TestPlayer.USERNAME)).isEqualTo(List.of("m3", "ok", "m4", "ok", "m5", "ok",
				"m6", "ok", "m7", "ok", "m8", "ok", "m9", "ok", "m10", "ok", "m11", "ok", "m12", "ok"));
	}

	@Test
	void anotherUsersMessagesCarryOnlyTheirOwnConversation() {
		replies(text("to player"), text("to other"), text("again to other"));
		assertThat(chat("{\"message\":\"player asks\"}")).hasStatusOk();
		assertThat(chatAs(TestPlayer.OTHER_USERNAME, "{\"message\":\"other asks\"}")).hasStatusOk();

		assertThat(chatAs(TestPlayer.OTHER_USERNAME, "{\"message\":\"other asks again\"}")).hasStatusOk();

		assertThat(sentAfterTheSystemPrompt()).extracting(Message::getText)
				.containsExactly("other asks", "to other", "other asks again");
		assertThat(storedTexts(TestPlayer.USERNAME)).containsExactly("player asks", "to player");
	}

	@Test
	void messageWithAToolCallStoresOnlyTheMessageAndTheFinalReply() {
		when(generator.generate("fire", "water", List.of())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));
		replies(toolCall("combine", "{\"a\":\"fire\",\"b\":\"water\"}"), text("You made Steam!"));
		assertThat(chat("{\"message\":\"combine fire and water\"}")).hasStatusOk();

		assertThat(chat("{\"message\":\"thanks\"}")).hasStatusOk();

		assertThat(sentAfterTheSystemPrompt())
				.extracting(Message::getMessageType, Message::getText)
				.containsExactly(tuple(MessageType.USER, "combine fire and water"),
						tuple(MessageType.ASSISTANT, "You made Steam!"),
						tuple(MessageType.USER, "thanks"));
	}

	/** reason: guard on Spring AI's tool loop and future streaming code. */
	@Test
	void toolStepTextIsNeitherReturnedNorRemembered() {
		when(generator.generate("fire", "water", List.of())).thenReturn(new GeneratedItem("Steam", "💨", List.of("gas", "hot")));
		AssistantMessage toolStep = AssistantMessage.builder().content("Let me combine those.")
				.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "combine", "{\"a\":\"fire\",\"b\":\"water\"}")))
				.build();
		replies(toolStep, text("You made Steam!"));

		assertThat(chat("{\"message\":\"combine fire and water\"}"))
				.hasStatusOk().bodyJson().extractingPath("$.reply").isEqualTo("You made Steam!");
		assertThat(storedTexts(TestPlayer.USERNAME)).containsExactly("combine fire and water", "You made Steam!");
	}

	@Test
	void failedMessagesAddNothingToTheConversation() {
		when(chatModel.call(any(Prompt.class)))
				.thenReturn(response(text("first reply")))
				.thenThrow(new RuntimeException("Failed to generate content"))
				.thenReturn(response(text("")))
				.thenReturn(response(text("next reply")));
		assertThat(chat("{\"message\":\"first\"}")).hasStatusOk();
		assertThat(chat("{\"message\":\"model fails\"}")).hasStatus(502);
		assertThat(chat("{\"message\":\"model says nothing\"}")).hasStatus(502);

		assertThat(chat("{\"message\":\"next\"}")).hasStatusOk();

		assertThat(sentAfterTheSystemPrompt()).extracting(Message::getText)
				.containsExactly("first", "first reply", "next");
	}

	@Test
	void replyOver4000CharactersComesBackWholeAndIsStoredCut() {
		replies(text("a".repeat(4001)));

		assertThat(chat("{\"message\":\"say a lot\"}"))
				.hasStatusOk().bodyJson().extractingPath("$.reply").isEqualTo("a".repeat(4001));
		assertThat(storedTexts(TestPlayer.USERNAME)).containsExactly("say a lot", "a".repeat(4000));
	}

	@Test
	void clearingTheChatAnswersNoContentAndTheNextMessageHasNoHistory() {
		replies(text("Try fire + water."), text("Hello again!"));
		assertThat(chat("{\"message\":\"what can I make with fire?\"}")).hasStatusOk();

		assertThat(clearChat()).hasStatus(204).body().isEmpty();

		assertThat(chat("{\"message\":\"hi\"}")).hasStatusOk();
		assertThat(sentAfterTheSystemPrompt()).extracting(Message::getText).containsExactly("hi");
	}

	@Test
	void clearingAnEmptyChatAnswersNoContent() {
		assertThat(clearChat()).hasStatus(204).body().isEmpty();
	}

	@Test
	void clearingTheChatLeavesOtherUsersConversations() {
		replies(text("to player"), text("to other"));
		assertThat(chat("{\"message\":\"player asks\"}")).hasStatusOk();
		assertThat(chatAs(TestPlayer.OTHER_USERNAME, "{\"message\":\"other asks\"}")).hasStatusOk();

		assertThat(clearChat().header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(TestPlayer.OTHER_USERNAME)))
				.hasStatus(204);

		assertThat(storedTexts(TestPlayer.OTHER_USERNAME)).isEmpty();
		assertThat(storedTexts(TestPlayer.USERNAME)).containsExactly("player asks", "to player");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void clearingTheChatIsLogged(CapturedOutput output) {
		assertThat(clearChat()).hasStatus(204);

		assertThat(output.getOut().lines().filter(line -> line.contains("Chat memory cleared for player")))
				.singleElement().asString().contains(" INFO ");
	}

	@Test
	void replyTextIsLeftOutOfToString() {
		assertThat(new ChatReply("Fire meets water: you made Steam!", List.of()).toString())
				.doesNotContain("Fire meets water");
	}

	private MockMvcTester.MockMvcRequestBuilder chat(String body) {
		return mvc.post().uri("/chat").contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private MockMvcTester.MockMvcRequestBuilder clearChat() {
		return mvc.delete().uri("/chat");
	}

	private MockMvcTester.MockMvcRequestBuilder chatAs(String username, String body) {
		return chat(body).header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(username));
	}

	/** The texts stored in the user's chat memory, oldest first. */
	private List<String> storedTexts(String username) {
		return findHistory.historyOf(username).stream().map(ChatEntry::content).toList();
	}

	/** The single log record ending with the message: its non-blank lines. */
	private static List<String> loggedRecord(CapturedOutput output, String message) {
		List<String> lines = output.getOut().lines().toList();
		List<Integer> starts = IntStream.range(0, lines.size()).filter(i -> lines.get(i).endsWith(message)).boxed().toList();
		assertThat(starts).hasSize(1);
		return Stream.concat(Stream.of(lines.get(starts.getFirst())), lines.stream().skip(starts.getFirst() + 1)
						.takeWhile(line -> !LOG_RECORD_START.matcher(line).lookingAt())
						.filter(line -> !line.isBlank()))
				.toList();
	}

	/** The model answers each call with the next message, the last one repeated. */
	private void replies(AssistantMessage first, AssistantMessage... rest) {
		ChatResponse[] more = Arrays.stream(rest).map(ChatControllerTest::response).toArray(ChatResponse[]::new);
		when(chatModel.call(any(Prompt.class))).thenReturn(response(first), more);
	}

	/** The first prompt sent to the model. */
	private Prompt prompt() {
		ArgumentCaptor<Prompt> prompts = ArgumentCaptor.forClass(Prompt.class);
		verify(chatModel, atLeastOnce()).call(prompts.capture());
		return prompts.getAllValues().getFirst();
	}

	/** The last prompt sent to the model. */
	private Prompt lastPrompt() {
		ArgumentCaptor<Prompt> prompts = ArgumentCaptor.forClass(Prompt.class);
		verify(chatModel, atLeastOnce()).call(prompts.capture());
		return prompts.getAllValues().getLast();
	}

	/** The messages of the last prompt after its system prompt. */
	private List<Message> sentAfterTheSystemPrompt() {
		List<Message> sent = lastPrompt().getInstructions();
		assertThat(sent.getFirst().getMessageType()).isEqualTo(MessageType.SYSTEM);
		return sent.subList(1, sent.size());
	}

	private static ChatResponse response(AssistantMessage message) {
		return new ChatResponse(List.of(new Generation(message)));
	}

	private static AssistantMessage text(String text) {
		return AssistantMessage.builder().content(text).build();
	}

	private static AssistantMessage toolCall(String name, String arguments) {
		return AssistantMessage.builder().content("")
				.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", name, arguments)))
				.build();
	}

}
