package fullclanker.alchemist.application;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.CombineResult;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.exception.ChatFailedException;
import fullclanker.alchemist.domain.exception.ChatToolFailedException;
import fullclanker.alchemist.domain.model.ChatRole;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.in.RememberChat;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import fullclanker.alchemist.domain.port.out.ChatAssistant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(TestPlayer.class)
@Transactional
class ChatServiceTest {

	private static final CombineResult STEAM =
			new CombineResult(new ItemDto(9L, "Steam", "💨", null, List.of("gas", "hot"), TestPlayer.USERNAME), true, true);

	@Autowired
	private SendChatMessage sendChat;

	@Autowired
	private RememberChat rememberChat;

	@Autowired
	private FindChatHistory findHistory;

	@MockitoBean
	private ChatAssistant assistant;

	@MockitoSpyBean
	private ChatHistoryService chatHistory;

	@Test
	void storedHistoryMessageToneAndThePlayersTurnReachTheModel() {
		rememberChat.remember(TestPlayer.USERNAME, "hi", "Hello, alchemist!");
		when(assistant.reply(any(), any(), any(), any())).thenReturn("Fire and water make steam.");

		sendChat.send(TestPlayer.USERNAME, "what makes steam?", Tone.SERIOUS);

		ArgumentCaptor<ChatTurn> turn = ArgumentCaptor.forClass(ChatTurn.class);
		verify(assistant).reply(
				eq(List.of(new ChatEntry(ChatRole.USER, "hi"), new ChatEntry(ChatRole.ASSISTANT, "Hello, alchemist!"))),
				eq("what makes steam?"), eq(Tone.SERIOUS), turn.capture());
		assertThat(turn.getValue().username()).isEqualTo(TestPlayer.USERNAME);
	}

	@Test
	void replyComesBackWithTheTurnsCombinesAndIsRemembered() {
		when(assistant.reply(any(), any(), any(), any())).thenAnswer(invocation -> {
			invocation.getArgument(3, ChatTurn.class).addCombined(STEAM);
			return "Fire meets water: you made Steam!";
		});

		ChatReply reply = sendChat.send(TestPlayer.USERNAME, "combine fire and water", Tone.FRIENDLY);

		assertThat(reply).isEqualTo(new ChatReply("Fire meets water: you made Steam!", List.of(STEAM)));
		assertThat(storedTexts()).containsExactly("combine fire and water", "Fire meets water: you made Steam!");
	}

	@Test
	void modelFailureComesOutUnchangedAndStoresNothing() {
		ChatFailedException failure = new ChatFailedException("Chat model failed, try again later", List.of(STEAM));
		when(assistant.reply(any(), any(), any(), any())).thenThrow(failure);

		assertThatThrownBy(() -> sendChat.send(TestPlayer.USERNAME, "combine fire and water", Tone.FRIENDLY))
				.isSameAs(failure);
		assertThat(storedTexts()).isEmpty();
	}

	@Test
	void toolFailureComesOutUnchangedAndStoresNothing() {
		ChatToolFailedException failure = new ChatToolFailedException(new IllegalStateException("unexpected"));
		when(assistant.reply(any(), any(), any(), any())).thenThrow(failure);

		assertThatThrownBy(() -> sendChat.send(TestPlayer.USERNAME, "combine fire and water", Tone.FRIENDLY))
				.isSameAs(failure);
		assertThat(storedTexts()).isEmpty();
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void messageIsLoggedWithTheTurnsCounters(CapturedOutput output) {
		when(assistant.reply(any(), any(), any(), any())).thenAnswer(invocation -> {
			ChatTurn turn = invocation.getArgument(3);
			turn.tryCountToolCall();
			turn.tryCountCombine();
			return "Fire meets water: you made Steam!";
		});

		sendChat.send(TestPlayer.USERNAME, "combine fire and water", Tone.WIZARD);

		assertThat(messageLine(output)).contains(" INFO ",
				"Chat message from player (tone=WIZARD, toolCalls=1, refusedToolCalls=0, combineRan=true, outcome=ok, duration=");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void modelFailureIsLoggedAsFailedWithTheTurnsCounters(CapturedOutput output) {
		when(assistant.reply(any(), any(), any(), any())).thenAnswer(invocation -> {
			ChatTurn turn = invocation.getArgument(3);
			turn.tryCountToolCall();
			turn.countRefusedToolCall();
			throw new ChatFailedException("Chat model made too many tool calls, try again later", List.of());
		});

		assertThatThrownBy(() -> sendChat.send(TestPlayer.USERNAME, "what do I have?", Tone.FRIENDLY))
				.isInstanceOf(ChatFailedException.class);

		assertThat(messageLine(output)).contains(" INFO ",
				"Chat message from player (tone=FRIENDLY, toolCalls=1, refusedToolCalls=1, combineRan=false, outcome=failed, duration=");
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void historyReadFailureIsLoggedAsFailedWithoutCallingTheModel(CapturedOutput output) {
		DataAccessResourceFailureException failure = new DataAccessResourceFailureException("database is locked");
		doThrow(failure).when(chatHistory).historyOf(anyString());

		assertThatThrownBy(() -> sendChat.send(TestPlayer.USERNAME, "hi", Tone.FRIENDLY)).isSameAs(failure);

		verify(assistant, never()).reply(any(), any(), any(), any());
		assertThat(messageLine(output)).contains(" INFO ",
				"Chat message from player (tone=FRIENDLY, toolCalls=0, refusedToolCalls=0, combineRan=false, outcome=failed, duration=");
	}

	/** The single per-message log line. */
	private static String messageLine(CapturedOutput output) {
		List<String> lines = output.getOut().lines().filter(line -> line.contains("Chat message from player")).toList();
		assertThat(lines).hasSize(1);
		return lines.getFirst();
	}

	/** The texts stored in the player's chat memory, oldest first. */
	private List<String> storedTexts() {
		return findHistory.historyOf(TestPlayer.USERNAME).stream().map(ChatEntry::content).toList();
	}

}
