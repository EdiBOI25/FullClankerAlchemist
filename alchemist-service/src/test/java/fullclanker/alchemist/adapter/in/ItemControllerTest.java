package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.TestPlayer;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.model.Tag;
import fullclanker.alchemist.domain.model.User;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.TagRepository;
import fullclanker.alchemist.domain.port.out.UserItemRepository;
import fullclanker.alchemist.domain.port.out.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestPlayer.class)
@Transactional
class ItemControllerTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private ItemRepository items;

	@Autowired
	private TagRepository tags;

	@Autowired
	private UserRepository users;

	@Autowired
	private UserItemRepository userItems;

	private Item saveItemOwnedBy(String username, Item item) {
		Item saved = items.save(item);
		userItems.addIfMissing(users.findByUsernameIgnoreCase(username).orElseThrow(), saved);
		return saved;
	}

	@Test
	void getItemsReturnsBaseItemsInDiscoveryOrder() {
		var json = assertThat(mvc.get().uri("/items")).hasStatusOk().bodyJson();

		json.extractingPath("$[0]").asMap().containsOnlyKeys("id", "name", "emoji", "iconUrl", "tags", "discoveredBy");
		json.extractingPath("$[*].name").asArray().containsExactly("fire", "water", "earth", "air");
		json.extractingPath("$[*].emoji").asArray().containsExactly("🔥", "💧", "🌍", "💨");
		json.extractingPath("$[*].tags").asArray()
				.containsExactly(List.of("hot"), List.of("fluid"), List.of("solid"), List.of("gas"));
	}

	@Test
	void baseItemsHaveNoDiscoverer() {
		assertThat(mvc.get().uri("/items"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].discoveredBy").asArray().containsExactly(null, null, null, null);
	}

	@Test
	void discoveredItemNamesItsDiscoverer() {
		User other = users.findByUsernameIgnoreCase(TestPlayer.OTHER_USERNAME).orElseThrow();
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of(), other));

		assertThat(mvc.get().uri("/items").param("scope", "all"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[4].discoveredBy").isEqualTo(TestPlayer.OTHER_USERNAME);
	}

	@Test
	void filterByOneTagIgnoresCase() {
		assertThat(mvc.get().uri("/items").param("tag", "HOT"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire");
	}

	@Test
	void filterByTagTrimsWhitespace() {
		assertThat(mvc.get().uri("/items").param("tag", " hot "))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire");
	}

	@Test
	void filterByTwoTagsReturnsOnlyItemsWithBoth() {
		Tag hot = tags.findByName("hot").orElseThrow();
		Tag solid = tags.findByName("solid").orElseThrow();
		saveItemOwnedBy(TestPlayer.USERNAME, new Item("lava", "🌋", Set.of(hot, solid)));

		assertThat(mvc.get().uri("/items").param("tag", "hot", "solid"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("lava");
	}

	@Test
	void filterByCommaSeparatedTagsReturnsOnlyItemsWithBoth() {
		Tag hot = tags.findByName("hot").orElseThrow();
		Tag solid = tags.findByName("solid").orElseThrow();
		saveItemOwnedBy(TestPlayer.USERNAME, new Item("lava", "🌋", Set.of(hot, solid)));

		assertThat(mvc.get().uri("/items").param("tag", "hot, solid"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("lava");
	}

	@Test
	void anotherUsersDiscoveryIsNotInMyItems() {
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of()));

		assertThat(mvc.get().uri("/items"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire", "water", "earth", "air");
		assertThat(mvc.get().uri("/items")
				.header(HttpHeaders.AUTHORIZATION, TestPlayer.basicAuth(TestPlayer.OTHER_USERNAME)))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire", "water", "earth", "air", "steam");
	}

	@Test
	void filterByTagOnlySearchesMyItems() {
		Tag hot = tags.findByName("hot").orElseThrow();
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("lava", "🌋", Set.of(hot)));

		assertThat(mvc.get().uri("/items").param("tag", "hot"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire");
	}

	@Test
	void scopeMineReturnsOnlyMyItems() {
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of()));

		assertThat(mvc.get().uri("/items").param("scope", "mine"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire", "water", "earth", "air");
	}

	@Test
	void scopeAllReturnsEveryItemInDiscoveryOrder() {
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of()));

		assertThat(mvc.get().uri("/items").param("scope", "all"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire", "water", "earth", "air", "steam");
	}

	@Test
	void scopeIgnoresCase() {
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of()));

		assertThat(mvc.get().uri("/items").param("scope", "ALL"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire", "water", "earth", "air", "steam");
	}

	@Test
	void scopeIgnoresSurroundingWhitespace() {
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("steam", "🌫️", Set.of()));

		assertThat(mvc.get().uri("/items").param("scope", " all "))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("fire", "water", "earth", "air", "steam");
	}

	@Test
	void arrayScopeReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items?scope[]=all"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void blankScopeReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items").param("scope", " "))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void filterByTwoTagsWithScopeMineOnlySearchesMyItems() {
		Tag hot = tags.findByName("hot").orElseThrow();
		Tag solid = tags.findByName("solid").orElseThrow();
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("lava", "🌋", Set.of(hot, solid)));

		assertThat(mvc.get().uri("/items").param("scope", "mine").param("tag", "hot", "solid"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

	@Test
	void filterByTwoTagsWithScopeAllSearchesEveryItem() {
		Tag hot = tags.findByName("hot").orElseThrow();
		Tag solid = tags.findByName("solid").orElseThrow();
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("lava", "🌋", Set.of(hot, solid)));
		saveItemOwnedBy(TestPlayer.OTHER_USERNAME, new Item("ember", "🔥", Set.of(hot)));

		assertThat(mvc.get().uri("/items").param("scope", "all").param("tag", "hot", "solid"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$[*].name").asArray().containsExactly("lava");
	}

	@Test
	void unknownScopeReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items").param("scope", "everyone"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void emptyScopeReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items?scope="))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void filterByUnknownTagReturnsEmptyList() {
		assertThat(mvc.get().uri("/items").param("tag", "unknown"))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

	@Test
	void blankTagReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items").param("tag", " "))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void emptyTagReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items?tag="))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void arrayTagReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items?tag[]=hot"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void overlongArrayTagReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items?tag[]=" + "a".repeat(31) + " "))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void tooLongTagReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items").param("tag", "a".repeat(31)))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void tooLongTagAfterTrimmingReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items").param("tag", "a".repeat(30) + " "))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void tooLongRepeatedTagAfterTrimmingReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items").param("tag", "a".repeat(30) + " ", "hot"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void tooLongCommaSeparatedTagAfterTrimmingReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items").param("tag", "a".repeat(30) + " ,hot"))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void blankCommaSeparatedTagReturnsBadRequestProblemDetail() {
		assertThat(mvc.get().uri("/items").param("tag", "hot, "))
				.hasStatus(400)
				.hasContentType("application/problem+json");
	}

	@Test
	void tagAtMaximumLengthIsAccepted() {
		assertThat(mvc.get().uri("/items").param("tag", "a".repeat(30)))
				.hasStatusOk()
				.bodyJson()
				.extractingPath("$").asArray().isEmpty();
	}

}
