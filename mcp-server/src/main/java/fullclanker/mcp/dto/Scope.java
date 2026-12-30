package fullclanker.mcp.dto;

/** Whose items a tool returns. Lowercase, because the tool's input schema lists the constants' names as the allowed values. */
public enum Scope {

	/** The player's own. */
	mine,

	/** Everyone's. */
	all

}
