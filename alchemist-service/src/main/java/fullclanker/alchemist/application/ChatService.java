package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ChatEntry;
import fullclanker.alchemist.domain.dto.ChatEvent;
import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.exception.ChatFailedException;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.port.in.FindChatHistory;
import fullclanker.alchemist.domain.port.in.RememberChat;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import fullclanker.alchemist.domain.port.out.ChatAssistant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.util.context.Context;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class ChatService implements SendChatMessage {

	private static final Logger log = LoggerFactory.getLogger(ChatService.class);

	private final FindChatHistory findHistory;

	private final RememberChat rememberChat;

	private final ChatAssistant assistant;

	public ChatService(FindChatHistory findHistory, RememberChat rememberChat, ChatAssistant assistant) {
		this.findHistory = findHistory;
		this.rememberChat = rememberChat;
		this.assistant = assistant;
	}

	@Override
	public ChatReply send(String username, String message, Tone tone) {
		ChatTurn turn = new ChatTurn(username);
		long started = System.nanoTime();
		boolean ok = false;
		try {
			String reply = assistant.reply(findHistory.historyOf(username), message, tone, turn);
			rememberChat.remember(username, message, reply);
			ok = true;
			return new ChatReply(reply, turn.combined());
		} finally {
			logMessage(turn, tone, ok ? Outcome.OK : Outcome.FAILED, started, false);
		}
	}

	@Override
	public Flux<ChatEvent> stream(String username, String message, Tone tone) {
		long started = System.nanoTime();
		List<ChatEntry> history;
		try {
			history = findHistory.historyOf(username);
		} catch (RuntimeException exception) {
			logMessage(new ChatTurn(username), tone, Outcome.FAILED, started, true);
			throw exception;
		}
		AtomicBoolean ended = new AtomicBoolean();
		return Flux.create(sink -> {
			ChatTurn turn = new ChatTurn(username, sink::next);
			FinalText reply = new FinalText(turn);
			sink.onCancel(() -> {
				if (ended.compareAndSet(false, true)) {
					logMessage(turn, tone, Outcome.CANCELLED, started, true);
				}
			});
			sink.onDispose(assistant.stream(history, message, tone, turn)
					.subscribe(
							text -> {
								reply.add(text);
								sink.next(new ChatEvent.Token(text));
							},
							error -> {
								if (ended.compareAndSet(false, true)) {
									logMessage(turn, tone, Outcome.FAILED, started, true);
									sink.error(error);
								}
							},
							() -> {
								if (!ended.compareAndSet(false, true)) {
									return;
								}
								try {
									String text = reply.text();
									if (text.isBlank()) {
										throw ChatFailedException.noReply(turn.combined());
									}
									rememberChat.remember(username, message, text);
								} catch (RuntimeException exception) {
									logMessage(turn, tone, Outcome.FAILED, started, true);
									sink.error(exception);
									return;
								}
								logMessage(turn, tone, Outcome.OK, started, true);
								sink.complete();
							},
							Context.of(sink.contextView())));
		});
	}

	/** The reply text written since the message's last tool call. */
	private static final class FinalText {

		private final ChatTurn turn;

		private final StringBuilder text = new StringBuilder();

		private int callsSeen;

		FinalText(ChatTurn turn) {
			this.turn = turn;
		}

		void add(String piece) {
			int calls = calls();
			if (calls != callsSeen) {
				text.setLength(0);
				callsSeen = calls;
			}
			text.append(piece);
		}

		/** Empty when a tool call came after the last piece. */
		String text() {
			return calls() == callsSeen ? text.toString() : "";
		}

		private int calls() {
			return turn.toolCalls() + turn.refusedToolCalls();
		}

	}

	/** How a message ended, as its log line shows it. */
	private enum Outcome {
		OK, FAILED, CANCELLED;

		@Override
		public String toString() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/** The message's one log line, never its text. */
	private static void logMessage(ChatTurn turn, Tone tone, Outcome outcome, long started, boolean streamed) {
		log.info("Chat message from {} (tone={}, toolCalls={}, refusedToolCalls={}, combineRan={}, outcome={}, duration={} ms, streamed={})",
				turn.username(), tone, turn.toolCalls(), turn.refusedToolCalls(), turn.combineRan(),
				outcome, Duration.ofNanos(System.nanoTime() - started).toMillis(), streamed);
	}

}
