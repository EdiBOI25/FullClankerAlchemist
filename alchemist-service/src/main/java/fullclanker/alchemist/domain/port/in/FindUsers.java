package fullclanker.alchemist.domain.port.in;

public interface FindUsers {

	/** The id of an existing user; throws IllegalStateException if there is none. */
	long idOf(String username);

}
