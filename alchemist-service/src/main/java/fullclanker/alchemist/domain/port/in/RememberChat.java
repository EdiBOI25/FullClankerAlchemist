package fullclanker.alchemist.domain.port.in;

public interface RememberChat {

	/** Stores a message and its reply, keeping the user's last 20 messages. */
	void remember(String username, String message, String reply);

}
