package fullclanker.mcp.dto;

import java.util.List;

/** An item as alchemist-service's {@code GET /items} returns it. */
public record ItemDto(Long id, String name, String emoji, String iconUrl, List<String> tags, String discoveredBy) {
}
