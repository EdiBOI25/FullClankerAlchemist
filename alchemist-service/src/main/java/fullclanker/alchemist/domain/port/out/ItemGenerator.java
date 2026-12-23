package fullclanker.alchemist.domain.port.out;

import fullclanker.alchemist.domain.dto.GeneratedItem;

import java.util.List;

public interface ItemGenerator {

	/** {@code similar}: names of existing items the AI may reuse, best first; never null, at most 5. */
	GeneratedItem generate(String nameA, String nameB, List<String> similar);

}
