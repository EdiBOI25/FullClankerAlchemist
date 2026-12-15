package fullclanker.alchemist.domain.port.in;

public interface ForgetChat {

	/** Deletes the user's stored chat messages. */
	void forget(String username);

}
