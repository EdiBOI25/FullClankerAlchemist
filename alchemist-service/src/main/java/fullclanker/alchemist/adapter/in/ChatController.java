package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.ChatEvent;
import fullclanker.alchemist.domain.dto.ChatReply;
import fullclanker.alchemist.domain.dto.ChatRequest;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.exception.ChatBusyException;
import fullclanker.alchemist.domain.port.in.FindUserId;
import fullclanker.alchemist.domain.port.in.ForgetChat;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
public class ChatController {

	private static final Logger log = LoggerFactory.getLogger(ChatController.class);

	private static final ServerSentEvent<Object> KEEP_ALIVE = ServerSentEvent.builder().comment("keep-alive").build();

	private final SendChatMessage sendChat;

	private final FindUserId users;

	private final ForgetChat forgetChat;

	private final ApiExceptionHandler problems;

	/** Time between keep-alive comments on an open stream. */
	private final Duration heartbeat;

	/** Ids of users with a chat request running. */
	private final Set<Long> busy = ConcurrentHashMap.newKeySet();

	public ChatController(SendChatMessage sendChat, FindUserId users, ForgetChat forgetChat, ApiExceptionHandler problems,
			@Value("${chat.stream.heartbeat}") Duration heartbeat) {
		this.sendChat = sendChat;
		this.users = users;
		this.forgetChat = forgetChat;
		this.problems = problems;
		if (heartbeat.isZero() || heartbeat.isNegative()) {
			throw new IllegalArgumentException("chat.stream.heartbeat must be positive, was " + heartbeat);
		}
		this.heartbeat = heartbeat;
	}

	@PostMapping("/chat")
	public ChatReply chat(@AuthenticationPrincipal UserDetails user, @Valid @RequestBody ChatRequest request) {
		Tone tone = Tone.from(request.tone());
		long userId = users.idOf(user.getUsername());
		lock(userId);
		try {
			return sendChat.send(user.getUsername(), request.message(), tone);
		} finally {
			busy.remove(userId);
		}
	}

	@PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public ResponseEntity<Flux<ServerSentEvent<Object>>> stream(@AuthenticationPrincipal UserDetails user,
			@Valid @RequestBody ChatRequest request) {
		Tone tone = Tone.from(request.tone());
		long userId = users.idOf(user.getUsername());
		lock(userId);
		Flux<ChatEvent> events;
		try {
			events = sendChat.stream(user.getUsername(), request.message(), tone);
		} catch (RuntimeException exception) {
			busy.remove(userId);
			throw exception;
		}
		AtomicBoolean unlocked = new AtomicBoolean();
		Runnable unlock = () -> {
			if (unlocked.compareAndSet(false, true)) {
				busy.remove(userId);
			}
		};
		Flux<ServerSentEvent<Object>> body = events
				.map(ChatController::toEvent)
				.doOnTerminate(unlock)
				.doOnCancel(unlock)
				.concatWith(Mono.just(event("done", "")))
				.onErrorResume(failure -> Mono.just(event("error", problems.chatStreamProblem(failure))));
		Flux<ServerSentEvent<Object>> withHeartbeats = body.publish(shared -> Flux.merge(shared, Flux.interval(heartbeat)
				.onBackpressureDrop()
				.map(tick -> KEEP_ALIVE)
				.takeUntilOther(shared.ignoreElements())));
		return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(withHeartbeats);
	}

	@DeleteMapping("/chat")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void clear(@AuthenticationPrincipal UserDetails user) {
		long userId = users.idOf(user.getUsername());
		lock(userId);
		try {
			forgetChat.forget(user.getUsername());
		} finally {
			busy.remove(userId);
		}
		log.info("Chat memory cleared for {}", user.getUsername());
	}

	/** The server-sent event for a chat event. */
	private static ServerSentEvent<Object> toEvent(ChatEvent event) {
		return switch (event) {
			case ChatEvent.Token token -> event("token", token.text());
			case ChatEvent.Status status -> event("status", status.text());
			case ChatEvent.Combined combined -> event("combined", combined.result());
		};
	}

	/** A named server-sent event with its data. */
	private static ServerSentEvent<Object> event(String name, Object data) {
		return ServerSentEvent.builder(data).event(name).build();
	}

	/** Marks the user's chat busy, or throws if it already is. */
	private void lock(long userId) {
		if (!busy.add(userId)) {
			throw new ChatBusyException();
		}
	}

}
