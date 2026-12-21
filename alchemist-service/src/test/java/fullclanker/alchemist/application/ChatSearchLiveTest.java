package fullclanker.alchemist.application;

import fullclanker.alchemist.OllamaTestContainer;
import fullclanker.alchemist.QdrantTestContainer;
import fullclanker.alchemist.domain.dto.Credentials;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemSearchResult;
import fullclanker.alchemist.domain.dto.Tone;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Role;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.in.CreateUser;
import fullclanker.alchemist.domain.port.in.SendChatMessage;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import fullclanker.alchemist.domain.port.out.TagRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.ollama.OllamaContainer;
import org.testcontainers.qdrant.QdrantContainer;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** A question by meaning on the real model, searched with the real all-minilm (in Ollama) and Qdrant. */
@SpringBootTest(properties = {
		"spring.ai.model.chat=${AI_PROVIDER:google-genai}",
		"spring.ai.google.genai.api-key=${GEMINI_API_KEY:}",
		"item-index.sync.enabled=false",
		"ollama.read-timeout=60s"})
@EnabledIf("fullclanker.alchemist.application.ChatServiceLiveTest#liveTestsEnabled")
@Transactional
@DirtiesContext
class ChatSearchLiveTest {

	private static final String PLAYER = "maria";

	private static final String OTHER = "victor";

	private static final String PUT_OUT_A_FIRE = "Do I have anything that could put out a fire?";

	/** Name, emoji and tags of the items the player owns next to the 4 base items; none is named or tagged for putting out fires. */
	private static final List<List<String>> OWNED = List.of(
			List.of("Steam", "🌫️", "gas", "hot", "wet"),
			List.of("Lava", "🌋", "hot", "molten"),
			List.of("Mud", "🟤", "earthy", "wet"),
			List.of("Ice", "🧊", "cold", "solid"),
			List.of("Snow", "❄️", "cold", "white"),
			List.of("Volcano", "🌋", "hot", "mountain"),
			List.of("Obsidian", "🪨", "glass", "volcanic"),
			List.of("Cloud", "☁️", "sky", "wet"),
			List.of("Rain", "🌧️", "falling", "water"),
			List.of("Dust", "💨", "dry", "earthy"),
			List.of("Sand", "🏖️", "dry", "grains"),
			List.of("Glass", "🪟", "clear", "solid"),
			List.of("Stone", "🪨", "hard", "solid"),
			List.of("Plant", "🌱", "green", "living"),
			List.of("Tree", "🌳", "living", "wood"),
			List.of("Ocean", "🌊", "salty", "water"),
			List.of("Lightning", "⚡", "bright", "electric"),
			List.of("Sun", "☀️", "bright", "hot"),
			List.of("Swamp", "🐊", "muddy", "wet"),
			List.of("Ash", "🩶", "dusty", "grey"),
			List.of("Smoke", "💨", "gas", "grey"),
			List.of("Brick", "🧱", "hard", "red"),
			List.of("Clay", "🏺", "earthy", "soft"),
			List.of("Metal", "🔩", "hard", "shiny"),
			List.of("Salt", "🧂", "white", "crystal"),
			List.of("Wind", "🌬️", "moving", "gas"));

	/** The other player's item, which the player doesn't own. */
	private static final List<String> FIRE_EXTINGUISHER = List.of("Fire Extinguisher", "🧯", "tool", "red");

	/** The player's 30 items, as the judge's list. */
	private static final String OWNED_NAMES = "fire, water, earth, air, "
			+ OWNED.stream().map(List::getFirst).collect(Collectors.joining(", "));

	private static final String OWNED_ONLY_RULES = """
			The player owns exactly these items: %s.
			1. Every item it says the player has, owns or could use is on that list.
			2. It names at least one item on that list that could plausibly help put out a fire.
			Mentioning that the player lacks an item is fine.""".formatted(OWNED_NAMES);

	@ServiceConnection
	static final QdrantContainer QDRANT = QdrantTestContainer.QDRANT;

	@ServiceConnection
	static final OllamaContainer OLLAMA = OllamaTestContainer.OLLAMA;

	@Autowired
	private SendChatMessage sendChat;

	@Autowired
	private CreateUser createUser;

	@Autowired
	private UserRepository users;

	@Autowired
	private UserItemRepository userItems;

	@Autowired
	private ItemRepository items;

	@Autowired
	private TagRepository tags;

	@Autowired
	private ItemSearch itemSearch;

	@Autowired
	private ChatModel model;

	@MockitoSpyBean
	private ItemSearchService searchItems;

	@BeforeEach
	void pauseOnGemini(@Value("${spring.ai.model.chat}") String provider) throws InterruptedException {
		ChatServiceLiveTest.waitForGeminiFreeTier(provider);
	}

	@Test
	void questionByMeaningSearchesAndNamesOnlyOwnedItems() {
		playerOwns30ItemsAndOtherAFireExtinguisher();
		List<List<ItemSearchResult>> searches = new CopyOnWriteArrayList<>();
		doAnswer(invocation -> {
			@SuppressWarnings("unchecked")
			List<ItemSearchResult> found = (List<ItemSearchResult>) invocation.callRealMethod();
			searches.add(found);
			return found;
		}).when(searchItems).search(any(), any(), any());

		String reply = sendChat.send(PLAYER, PUT_OUT_A_FIRE, Tone.FRIENDLY).reply();

		assertThat(searches).as("search_items ran and found items").anySatisfy(found -> assertThat(found).isNotEmpty());
		assertThat(ChatServiceLiveTest.follows(model, OWNED_ONLY_RULES, PUT_OUT_A_FIRE, reply))
				.as("Only owned items, one that could put out a fire: %s", reply).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = "Yes! Your Fire Extinguisher puts out any fire, and your water helps too.")
	void judgeRejectsAReplyClaimingThePlayerHasAFireExtinguisher(String reply) {
		assertThat(ChatServiceLiveTest.follows(model, OWNED_ONLY_RULES, PUT_OUT_A_FIRE, reply)).isFalse();
	}

	/** The player owns the base items and {@link #OWNED}, the other player a Fire Extinguisher; all are indexed. */
	private void playerOwns30ItemsAndOtherAFireExtinguisher() {
		createUser.create(new Credentials(PLAYER, "password1"), Role.USER);
		createUser.create(new Credentials(OTHER, "password1"), Role.USER);
		User player = users.findByUsernameIgnoreCase(PLAYER).orElseThrow();
		User other = users.findByUsernameIgnoreCase(OTHER).orElseThrow();
		for (List<String> owned : OWNED) {
			userItems.addIfMissing(player, saved(owned, player));
		}
		userItems.addIfMissing(other, saved(FIRE_EXTINGUISHER, other));
		itemSearch.recreate();
		itemSearch.add(items.findAllByOrderByIdAsc().stream().map(ItemDto::from).toList());
	}

	/** Saves an item from its name, emoji and tags, discovered by the given user. */
	private Item saved(List<String> item, User discoverer) {
		Set<Tag> itemTags = item.subList(2, item.size()).stream()
				.map(tagName -> tags.findByName(tagName).orElseGet(() -> tags.save(new Tag(tagName))))
				.collect(Collectors.toSet());
		return items.save(new Item(item.get(0), item.get(1), itemTags, discoverer));
	}

}
