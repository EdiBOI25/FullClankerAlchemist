package fullclanker.ai.service;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import fullclanker.ai.dto.GeneratedItem;
import fullclanker.ai.exception.ItemGenerationException;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.time.Duration;
import java.util.regex.Pattern;

@Service
public class ChatClientItemGenerator {

	private static final Logger log = LoggerFactory.getLogger(ChatClientItemGenerator.class);

	private static final Resource SYSTEM_PROMPT = new ClassPathResource("prompts/item-generator-system.st");
	private static final Resource USER_PROMPT = new ClassPathResource("prompts/item-generator-user.st");
	private static final Resource USER_PROMPT_WITH_SIMILAR = new ClassPathResource("prompts/item-generator-user-similar.st");
	private static final Pattern MARKS = Pattern.compile("\\p{M}+");
	private static final Map<String, String> LETTERS = Map.ofEntries(
			Map.entry("ß", "ss"), Map.entry("ẞ", "SS"),
			Map.entry("æ", "ae"), Map.entry("Æ", "AE"),
			Map.entry("œ", "oe"), Map.entry("Œ", "OE"),
			Map.entry("ø", "o"), Map.entry("Ø", "O"),
			Map.entry("ł", "l"), Map.entry("Ł", "L"),
			Map.entry("ı", "i"),
			Map.entry("đ", "d"), Map.entry("Đ", "D"),
			Map.entry("ħ", "h"), Map.entry("Ħ", "H"),
			Map.entry("ð", "d"), Map.entry("Ð", "D"),
			Map.entry("þ", "th"), Map.entry("Þ", "Th"),
			Map.entry("ŧ", "t"), Map.entry("Ŧ", "T"),
			Map.entry("ŋ", "ng"), Map.entry("Ŋ", "NG"),
			Map.entry("ə", "e"), Map.entry("Ə", "E"),
			Map.entry("·", ""),
			Map.entry("‘", "'"), Map.entry("’", "'"),
			Map.entry("ʻ", "'"), Map.entry("ʼ", "'"),
			Map.entry("“", "\""), Map.entry("”", "\""),
			Map.entry("–", "-"), Map.entry("—", "-"));

	private final ChatClient chat;
	private final Validator validator;

	public ChatClientItemGenerator(ChatClient.Builder builder, Validator validator) {
		this.chat = builder.build();
		this.validator = validator;
	}

	public GeneratedItem generate(String nameA, String nameB, List<String> similar) {
		long started = System.nanoTime();
		GeneratedItem generated;
		try {
			generated = attempt(nameA, nameB, similar);
		} catch (ItemGenerationException first) {
			log.warn("AI result generation failed for {} + {}; retrying", nameA, nameB, first);
			try {
				generated = attempt(nameA, nameB, similar);
			} catch (ItemGenerationException second) {
				second.addSuppressed(first);
				throw second;
			}
		}
		log.info("Generated item for {} + {} -> {} (duration={} ms)", nameA, nameB, generated.name(),
				Duration.ofNanos(System.nanoTime() - started).toMillis());
		return generated;
	}

	private GeneratedItem attempt(String nameA, String nameB, List<String> similar) {
		Resource userPrompt = similar.isEmpty() ? USER_PROMPT : USER_PROMPT_WITH_SIMILAR;
		GeneratedItem item;
		try {
			item = chat.prompt()
					.system(SYSTEM_PROMPT)
					.user(u -> u.text(userPrompt).param("a", nameA).param("b", nameB)
							.param("similar", String.join(", ", similar)))
					.call()
					.entity(GeneratedItem.class, ChatClient.EntityParamSpec::useProviderStructuredOutput);
		} catch (RuntimeException e) {
			throw new ItemGenerationException("AI call failed for %s + %s".formatted(nameA, nameB), e);
		}
		if (item == null) {
			throw new ItemGenerationException("AI returned no item for %s + %s".formatted(nameA, nameB));
		}
		GeneratedItem normalized = normalize(item);
		Set<ConstraintViolation<GeneratedItem>> violations = validator.validate(normalized);
		if (!violations.isEmpty()) {
			throw new ItemGenerationException("AI returned an invalid item for %s + %s".formatted(nameA, nameB),
					new ConstraintViolationException(violations));
		}
		return normalized;
	}

	private GeneratedItem normalize(GeneratedItem item) {
		String name = item.name() == null ? null : fold(item.name()).trim();
		var tags = item.tags() == null ? null : item.tags().stream()
				.map(tag -> tag == null ? null : fold(tag).trim().toLowerCase(Locale.ROOT))
				.toList();
		return new GeneratedItem(name, item.emoji(), tags);
	}

	private static String fold(String text) {
		String folded = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKD)).replaceAll("");
		for (var letter : LETTERS.entrySet()) {
			folded = folded.replace(letter.getKey(), letter.getValue());
		}
		return folded;
	}

}
