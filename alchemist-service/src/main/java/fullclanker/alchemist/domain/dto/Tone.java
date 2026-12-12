package fullclanker.alchemist.domain.dto;

/** How the chat's game master answers. */
public enum Tone {

	FRIENDLY,
	SERIOUS,
	WIZARD;

	/** Parses a tone, ignoring case and surrounding whitespace; {@code null} (not given) is {@link #FRIENDLY}. */
	public static Tone from(String value) {
		if (value == null) {
			return FRIENDLY;
		}
		for (Tone tone : values()) {
			if (tone.name().equalsIgnoreCase(value.strip())) {
				return tone;
			}
		}
		throw new IllegalArgumentException("Tone must be friendly, serious or wizard");
	}

}
