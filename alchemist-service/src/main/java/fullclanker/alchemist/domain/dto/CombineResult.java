package fullclanker.alchemist.domain.dto;

/** {@code newForUser}: the user didn't own the item before; {@code firstDiscovery}: the item didn't exist before. */
public record CombineResult(ItemDto item, boolean newForUser, boolean firstDiscovery) {
}
