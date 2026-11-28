package fullclanker.alchemist.domain.dto;

/** Whose items or recipes a query returns: the user's own or everyone's. */
public enum Scope {

	MINE,
	ALL;

	/** Parses "mine" or "all", ignoring case. */
	public static Scope from(String value) {
		for (Scope scope : values()) {
			if (scope.name().equalsIgnoreCase(value)) {
				return scope;
			}
		}
		throw new IllegalArgumentException("Scope must be mine or all");
	}

}
