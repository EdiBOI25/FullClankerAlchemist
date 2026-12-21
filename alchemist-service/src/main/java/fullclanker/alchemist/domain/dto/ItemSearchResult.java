package fullclanker.alchemist.domain.dto;

import java.util.List;

/** An item found by meaning: the {@link ItemDto} fields plus {@code score}, the similarity to the query (0 to 1). */
public record ItemSearchResult(Long id, String name, String emoji, String iconUrl, List<String> tags,
		String discoveredBy, double score) {

	public static ItemSearchResult of(ItemDto item, double score) {
		return new ItemSearchResult(item.id(), item.name(), item.emoji(), item.iconUrl(), item.tags(),
				item.discoveredBy(), score);
	}

}
