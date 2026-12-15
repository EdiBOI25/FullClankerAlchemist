package fullclanker.alchemist.adapter.in;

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
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@RestController
public class ChatController {

	private static final Logger log = LoggerFactory.getLogger(ChatController.class);

	private final SendChatMessage sendChat;

	private final FindUserId users;

	private final ForgetChat forgetChat;

	/** Ids of users with a chat request running. */
	private final Set<Long> busy = ConcurrentHashMap.newKeySet();

	public ChatController(SendChatMessage sendChat, FindUserId users, ForgetChat forgetChat) {
		this.sendChat = sendChat;
		this.users = users;
		this.forgetChat = forgetChat;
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

	/** Marks the user's chat busy, or throws if it already is. */
	private void lock(long userId) {
		if (!busy.add(userId)) {
			throw new ChatBusyException();
		}
	}

}
