package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.CombineResult;
import fullclanker.alchemist.domain.dto.GeneratedItem;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemMatch;
import fullclanker.alchemist.domain.exception.AiServiceUnavailableException;
import fullclanker.alchemist.domain.exception.ItemNotFoundException;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.exception.NewPairLimitException;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Recipe;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.CombineItems;
import fullclanker.alchemist.domain.port.out.ItemGenerator;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import fullclanker.alchemist.domain.port.out.TagRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class CombineService implements CombineItems {

	private static final Logger log = LoggerFactory.getLogger(CombineService.class);
	private static final int SIMILAR_LIMIT = 5;

	private final ItemRepository items;
	private final TagRepository tags;
	private final RecipeRepository recipes;
	private final UserRepository users;
	private final UserItemRepository userItems;
	private final ItemGenerator generator;
	private final ItemSearch itemSearch;
	private final TransactionTemplate transactions;
	private final double similarMinScore;
	private final int maxNewPairsPerDay;
	private final Clock clock;
	private final Map<Long, Integer> newPairsByUserId = new HashMap<>();
	private LocalDate countedDay;

	public CombineService(ItemRepository items, TagRepository tags, RecipeRepository recipes, UserRepository users,
			UserItemRepository userItems, ItemGenerator generator, ItemSearch itemSearch,
			TransactionTemplate transactions, @Value("${search.similar-min-score}") double similarMinScore,
			@Value("${combine.max-new-pairs-per-day}") int maxNewPairsPerDay, Clock clock) {
		this.items = items;
		this.tags = tags;
		this.recipes = recipes;
		this.users = users;
		this.userItems = userItems;
		this.generator = generator;
		this.itemSearch = itemSearch;
		this.transactions = transactions;
		this.similarMinScore = similarMinScore;
		this.maxNewPairsPerDay = maxNewPairsPerDay;
		this.clock = clock;
	}

	@Override
	public CombineResult combine(String username, String nameA, String nameB) {
		User user = users.findByUsernameIgnoreCase(username)
				.orElseThrow(() -> new IllegalStateException("Unknown user " + username));
		Item itemA = findOwnedItem(user, nameA, null);
		Item itemB = findOwnedItem(user, nameB, itemA);
		Item left = itemA.getId() <= itemB.getId() ? itemA : itemB;
		Item right = left == itemA ? itemB : itemA;

		return recipes.findByItemA_IdAndItemB_Id(left.getId(), right.getId())
				.map(recipe -> {
					// Checked outside a transaction so a repeat combine doesn't take the write lock (ADR-0012)
					boolean newForUser = !userItems.existsByUser_IdAndItem_Id(user.getId(), recipe.getResult().getId())
							&& Boolean.TRUE.equals(transactions.execute(status -> userItems.addIfMissing(user, recipe.getResult()) == 1));
					return new CombineResult(ItemDto.from(recipe.getResult()), newForUser, false);
				})
				.orElseGet(() -> generate(user, left, right));
	}

	/** An item the user doesn't own is reported like an unknown one; {@code checked} is an item already found owned, so a self-combine checks once. */
	private Item findOwnedItem(User user, String name, Item checked) {
		String normalizedName = name == null ? "" : name.trim();
		if (normalizedName.isBlank()) {
			throw new IllegalArgumentException("Item name cannot be blank");
		}
		return items.findByNameIgnoreCase(normalizedName)
				.filter(item -> (checked != null && item.getId().equals(checked.getId()))
						|| userItems.existsByUser_IdAndItem_Id(user.getId(), item.getId()))
				.orElseThrow(() -> new ItemNotFoundException(normalizedName));
	}

	/** Counts a new pair for the user and returns its day, or refuses it at the limit. */
	private synchronized LocalDate countNewPair(User user) {
		LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
		if (!today.equals(countedDay)) {
			newPairsByUserId.clear();
			countedDay = today;
		}
		int count = newPairsByUserId.getOrDefault(user.getId(), 0);
		if (count >= maxNewPairsPerDay) {
			log.warn("New pair refused for {}: today's limit of {} is reached", user.getUsername(), maxNewPairsPerDay);
			throw new NewPairLimitException(maxNewPairsPerDay);
		}
		newPairsByUserId.put(user.getId(), count + 1);
		return today;
	}

	/** Takes back a pair counted on the given day, unless a new day has started. */
	private synchronized void giveBackNewPair(User user, LocalDate day) {
		if (day.equals(countedDay)) {
			newPairsByUserId.merge(user.getId(), -1, Integer::sum);
		}
	}

	private CombineResult generate(User user, Item left, Item right) {
		LocalDate day = countNewPair(user);
		GeneratedItem generated;
		try {
			generated = generator.generate(left.getName(), right.getName(), findSimilar(left, right));
		} catch (AiServiceUnavailableException e) {
			giveBackNewPair(user, day);
			throw e;
		}
		CombineResult combined = transactions.execute(status -> {
			Optional<Recipe> existingRecipe = recipes.findByItemA_IdAndItemB_Id(left.getId(), right.getId());
			if (existingRecipe.isPresent()) {
				Item known = existingRecipe.get().getResult();
				boolean newForUser = userItems.addIfMissing(user, known) == 1;
				return new CombineResult(ItemDto.from(known), newForUser, false);
			}

			String name = generated.name().trim();
			// Shortcut: SQLite folds only ASCII case, so "Éclair" and "éclair" become two items; fix both the lookup and the column if accented names matter
			Optional<Item> existingItem = items.findByNameIgnoreCase(name);
			// A reused item keeps its discoverer; only the new recipe gets the current user
			Item result = existingItem.orElseGet(() -> create(name, generated, user));
			recipes.save(new Recipe(left, right, result, user));
			boolean newForUser = userItems.addIfMissing(user, result) == 1;
			return new CombineResult(ItemDto.from(result), newForUser, existingItem.isEmpty());
		});
		if (combined.firstDiscovery()) {
			try {
				itemSearch.add(List.of(combined.item()));
			} catch (ItemSearchUnavailableException e) {
				log.warn("New item {} not indexed: {}", combined.item().name(), e.getMessage());
			}
		}
		return combined;
	}

	/** Names of existing items close to the pair, best first; none when the search is down. Items no recipe makes any more are left out: their deleted recipes were bad results. */
	private List<String> findSimilar(Item left, Item right) {
		List<Long> inputIds = List.of(left.getId(), right.getId());
		Map<Long, ItemDto> inputs = findById(inputIds);
		String query = inputs.get(left.getId()).indexText() + "; " + inputs.get(right.getId()).indexText();
		List<Long> excludedIds = new ArrayList<>(inputIds);
		excludedIds.addAll(items.findIdsWithoutRecipe(Item.BASE_NAMES));
		List<Long> similarIds;
		try {
			similarIds = itemSearch.search(query, null, excludedIds, SIMILAR_LIMIT).stream()
					.filter(match -> match.score() >= similarMinScore)
					.map(ItemMatch::itemId)
					.toList();
		} catch (ItemSearchUnavailableException e) {
			log.warn("Similar items skipped for {} + {}: {}", left.getName(), right.getName(), e.getMessage());
			return List.of();
		}
		if (similarIds.isEmpty()) {
			return List.of();
		}
		Map<Long, ItemDto> found = findById(similarIds);
		return similarIds.stream().filter(found::containsKey).map(id -> found.get(id).name()).toList();
	}

	private Map<Long, ItemDto> findById(List<Long> ids) {
		return items.findAllByIdIn(ids).stream()
				.map(ItemDto::from)
				.collect(Collectors.toMap(ItemDto::id, Function.identity()));
	}

	private Item create(String name, GeneratedItem generated, User discoverer) {
		Set<Tag> itemTags = generated.tags().stream()
				.map(this::findOrCreateTag)
				.collect(Collectors.toSet());
		return items.save(new Item(name, generated.emoji(), itemTags, discoverer));
	}

	// Shortcut: duplicates BaseItemSeeder's tag find-or-create; extract a shared helper only if a third caller needs it
	private Tag findOrCreateTag(String name) {
		String normalizedName = name.trim().toLowerCase(Locale.ROOT);
		return tags.findByName(normalizedName)
				.orElseGet(() -> tags.save(new Tag(normalizedName)));
	}

}
