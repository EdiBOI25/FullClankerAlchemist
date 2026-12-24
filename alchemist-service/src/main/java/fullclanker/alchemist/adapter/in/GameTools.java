package fullclanker.alchemist.adapter.in;

import fullclanker.alchemist.domain.dto.CombineResult;
import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.dto.ItemSearchResult;
import fullclanker.alchemist.domain.dto.RecipeDto;
import fullclanker.alchemist.domain.dto.Scope;
import fullclanker.alchemist.domain.exception.AiServiceUnavailableException;
import fullclanker.alchemist.domain.exception.InvalidToolInputException;
import fullclanker.alchemist.domain.exception.ItemGenerationException;
import fullclanker.alchemist.domain.exception.ItemNotFoundException;
import fullclanker.alchemist.domain.exception.ItemSearchUnavailableException;
import fullclanker.alchemist.domain.exception.NewPairLimitException;
import fullclanker.alchemist.domain.model.ChatTurn;
import fullclanker.alchemist.domain.port.in.CombineItems;
import fullclanker.alchemist.domain.port.in.FindItems;
import fullclanker.alchemist.domain.port.in.FindRecipes;
import fullclanker.alchemist.domain.port.in.SearchItems;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The chat model's tools. They act as the user of the {@link ChatTurn} in the tool context, check inputs like the
 * REST API, and answer a bad call with a {@link ToolError} the model can read instead of failing the request.
 */
@Component
public class GameTools {

	private static final Logger log = LoggerFactory.getLogger(GameTools.class);

	private static final int MAX_ITEM_NAME_LENGTH = 50;

	private static final int MAX_TAG_LENGTH = 30;

	private static final int MAX_QUERY_LENGTH = 100;

	private static final String SCOPE_DESCRIPTION = "\"mine\" (default): the player's own; \"all\": everyone's";

	private final FindItems findItems;

	private final FindRecipes findRecipes;

	private final CombineItems combineItems;

	private final SearchItems searchItems;

	public GameTools(FindItems findItems, FindRecipes findRecipes, CombineItems combineItems, SearchItems searchItems) {
		this.findItems = findItems;
		this.findRecipes = findRecipes;
		this.combineItems = combineItems;
		this.searchItems = searchItems;
	}

	/** A tool's answer when its call can't be done; the model reads the message and can try something else. */
	public record ToolError(String error) {
	}

	/** A recipe and the names of its items the player doesn't own. */
	public record PlayerRecipe(RecipeDto recipe, List<String> notOwned) {
	}

	/** An item found by meaning and whether the player owns it. */
	public record PlayerItemMatch(ItemSearchResult item, boolean owned) {
	}

	@Tool(name = "list_items", description = """
			Lists items with their emoji, tags and who discovered them first. \
			Scope "mine" lists the player's collection, "all" every item anyone has discovered. \
			With tags, lists only the items that have every one of them.""")
	public Object listItems(
			@ToolParam(required = false, description = SCOPE_DESCRIPTION) String scope,
			@ToolParam(required = false, description = "Tag names in English, e.g. [\"hot\"]") List<String> tags,
			ToolContext toolContext) {
		ChatTurn turn = turnOf(toolContext);
		return counted(turn, () -> {
			Scope parsedScope = parsedScope(scope);
			List<String> parsedTags = tags == null || tags.isEmpty() ? List.of() : normalizedTags(tags);
			turn.status("looking at " + whose(parsedScope) + " items"
					+ (parsedTags.isEmpty() ? "" : " tagged " + String.join(", ", parsedTags)));
			if (parsedTags.isEmpty()) {
				return findItems.findAll(turn.username(), parsedScope);
			}
			return findItems.findByTags(turn.username(), parsedScope, parsedTags);
		});
	}

	@Tool(name = "get_recipes", description = """
			Lists known recipes: two input items and the item they make, \
			with notOwned: the names of those three the player doesn't own (empty: the player owns them all). \
			With an item, lists the recipes that make it first, then the ones that use it; \
			an empty list means no recipe in that scope makes or uses it. \
			Scope "mine" lists recipes whose inputs and result are all in the player's collection, "all" every recipe.""")
	public Object getRecipes(
			@ToolParam(required = false, description = "Item name as stored, in English, e.g. \"steam\"") String item,
			@ToolParam(required = false, description = SCOPE_DESCRIPTION) String scope,
			ToolContext toolContext) {
		ChatTurn turn = turnOf(toolContext);
		return counted(turn, () -> {
			Scope parsedScope = parsedScope(scope);
			String name = item == null ? null : normalizedItem(item);
			if (name != null) {
				turn.status("looking up recipes for " + name);
			} else {
				turn.status("looking up " + whose(parsedScope) + " recipes");
			}
			List<RecipeDto> recipes = name == null
					? findRecipes.findAll(turn.username(), parsedScope)
					: findRecipes.findByItem(turn.username(), parsedScope, name);
			return withNotOwned(turn.username(), recipes);
		});
	}

	@Tool(name = "combine", description = """
			Combines two items from the player's collection and adds the result to it. \
			Use it only when the player clearly asks to combine; at most one combine per message. \
			Returns the item, newForUser (the player didn't own it before) and firstDiscovery (nobody had made it before).""")
	public Object combine(
			@ToolParam(description = "First item name as stored, in English") String a,
			@ToolParam(description = "Second item name as stored, in English; may be the same item again") String b,
			ToolContext toolContext) {
		ChatTurn turn = turnOf(toolContext);
		return counted(turn, () -> {
			String nameA = normalizedItem(a);
			String nameB = normalizedItem(b);
			if (!turn.tryCountCombine()) {
				return new ToolError("Limit reached: at most " + ChatTurn.MAX_COMBINES + " combine per message");
			}
			turn.status("combining " + nameA + " + " + nameB);
			CombineResult result = combineItems.combine(turn.username(), nameA, nameB);
			turn.addCombined(result);
			return result;
		});
	}

	@Tool(name = "search_items", description = """
			Finds up to 5 items closest in meaning to the query, best first. \
			Each match has the item with its score (similarity, 0 to 1) and owned (the player owns it). \
			Scope "mine" searches the player's collection, "all" every item anyone has discovered.""")
	public Object searchItems(
			@ToolParam(description = "Kinds of things to look for, in English, e.g. \"brick, stone, wood\"") String query,
			@ToolParam(required = false, description = SCOPE_DESCRIPTION) String scope,
			ToolContext toolContext) {
		ChatTurn turn = turnOf(toolContext);
		return counted(turn, () -> {
			String text = normalizedQuery(query);
			Scope parsedScope = parsedScope(scope);
			turn.status("searching for " + text);
			try {
				return withOwned(turn.username(), parsedScope, searchItems.search(turn.username(), parsedScope, text));
			} catch (ItemSearchUnavailableException exception) {
				log.warn("Item search unavailable: {}", exception.getMessage());
				return new ToolError("Item search is unavailable. Don't search again for this message; use list_items instead");
			}
		});
	}

	/** With scope mine every match is the player's; with all, each is checked against the player's items. */
	private List<PlayerItemMatch> withOwned(String username, Scope scope, List<ItemSearchResult> matches) {
		if (scope == Scope.MINE) {
			return matches.stream().map(match -> new PlayerItemMatch(match, true)).toList();
		}
		Set<Long> owned = findItems.findAll(username, Scope.MINE).stream()
				.map(ItemDto::id)
				.collect(Collectors.toSet());
		return matches.stream().map(match -> new PlayerItemMatch(match, owned.contains(match.id()))).toList();
	}

	private List<PlayerRecipe> withNotOwned(String username, List<RecipeDto> recipes) {
		Set<String> owned = findItems.findAll(username, Scope.MINE).stream()
				.map(ItemDto::name)
				.collect(Collectors.toSet());
		return recipes.stream()
				.map(recipe -> new PlayerRecipe(recipe, Stream.of(recipe.itemA(), recipe.itemB(), recipe.result())
						.map(ItemDto::name)
						.filter(name -> !owned.contains(name))
						.distinct()
						.toList()))
				.toList();
	}

	private static ChatTurn turnOf(ToolContext toolContext) {
		if (toolContext != null && toolContext.getContext().get(ChatTurn.CONTEXT_KEY) instanceof ChatTurn turn) {
			return turn;
		}
		throw new IllegalStateException("Tool called without a ChatTurn in its tool context");
	}

	/** Runs the call if the message has calls left; bad input and a failed combine become a ToolError, any other failure fails the request. */
	private static Object counted(ChatTurn turn, Supplier<Object> call) {
		if (!turn.tryCountToolCall()) {
			turn.countRefusedToolCall();
			return new ToolError("Limit reached: at most " + ChatTurn.MAX_TOOL_CALLS + " tool calls per message");
		}
		try {
			return call.get();
		} catch (InvalidToolInputException | ItemNotFoundException | ItemGenerationException
				| AiServiceUnavailableException | NewPairLimitException exception) {
			return new ToolError(exception.getMessage());
		}
	}

	/** Whose things a scope covers, for status text. */
	private static String whose(Scope scope) {
		return scope == Scope.ALL ? "everyone's" : "your";
	}

	/** "mine" (also when not given) or "all", like REST. */
	private static Scope parsedScope(String scope) {
		try {
			return Scope.from(scope);
		} catch (IllegalArgumentException exception) {
			throw new InvalidToolInputException(exception.getMessage());
		}
	}

	/** Strips surrounding whitespace, then requires 1 to 50 characters, like GET /recipes. */
	private static String normalizedItem(String item) {
		String name = item == null ? "" : item.strip();
		if (name.isEmpty() || name.length() > MAX_ITEM_NAME_LENGTH) {
			throw new InvalidToolInputException("Item must be 1 to " + MAX_ITEM_NAME_LENGTH + " characters");
		}
		return name;
	}

	/** Strips surrounding whitespace, then requires 1 to 100 code points, like GET /items/search. */
	private static String normalizedQuery(String query) {
		String text = query == null ? "" : query.strip();
		int length = text.codePointCount(0, text.length());
		if (length < 1 || length > MAX_QUERY_LENGTH) {
			throw new InvalidToolInputException("Query must be 1 to " + MAX_QUERY_LENGTH + " characters");
		}
		return text;
	}

	/** Strips each tag, then requires 1 to 30 characters, like GET /items. */
	private static List<String> normalizedTags(List<String> tags) {
		List<String> normalized = tags.stream()
				.map(tag -> tag == null ? "" : tag.strip())
				.toList();
		if (normalized.stream().anyMatch(tag -> tag.isEmpty() || tag.length() > MAX_TAG_LENGTH)) {
			throw new InvalidToolInputException("Tag fields must be valid");
		}
		return normalized;
	}

}
