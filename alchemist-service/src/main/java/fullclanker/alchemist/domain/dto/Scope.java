package fullclanker.alchemist.domain.dto;

/** Whose items or recipes a query returns: the user's own or everyone's. */
public enum Scope {

	MINE,
	ALL;

	/** Parses "mine" or "all", ignoring case and surrounding whitespace; {@code null} (not given) is {@link #MINE}. */
	public static Scope from(String value) {
		if (value == null) {
			return MINE;
		}
		for (Scope scope : values()) {
			if (scope.name().equalsIgnoreCase(value.strip())) {
				return scope;
			}
		}
		throw new IllegalArgumentException("Scope must be mine or all");
	}

}
