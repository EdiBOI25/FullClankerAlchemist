package fullclanker.alchemist.domain.dto;

import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Tag;

import java.util.List;

/** {@code discoveredBy}: the username of the user who first created the item, as stored; null for the base items. */
public record ItemDto(Long id, String name, String emoji, String iconUrl, List<String> tags, String discoveredBy) {

	public static ItemDto from(Item item) {
		List<String> tagNames = item.getTags().stream()
				.map(Tag::getName)
				.sorted()
				.toList();
		String discoveredBy = item.getDiscoveredBy() == null ? null : item.getDiscoveredBy().getUsername();
		return new ItemDto(item.getId(), item.getName(), item.getEmoji(), item.getIconUrl(), tagNames, discoveredBy);
	}

	/** The text the item is indexed as, e.g. "Steam: gas, hot". */
	public String indexText() {
		return name + ": " + String.join(", ", tags);
	}

}
