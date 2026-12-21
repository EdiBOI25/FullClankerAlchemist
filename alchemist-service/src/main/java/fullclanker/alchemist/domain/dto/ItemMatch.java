package fullclanker.alchemist.domain.dto;

/** One item the vector index found; {@code score}: the cosine similarity to the query, 0 to 1. */
public record ItemMatch(Long itemId, double score) {
}
