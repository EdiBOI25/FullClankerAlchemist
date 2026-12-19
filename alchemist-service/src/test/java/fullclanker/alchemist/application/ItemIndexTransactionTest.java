package fullclanker.alchemist.application;

import fullclanker.alchemist.domain.dto.ItemDto;
import fullclanker.alchemist.domain.port.in.SyncItemIndex;
import fullclanker.alchemist.domain.port.out.ItemSearch;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

@SpringBootTest
class ItemIndexTransactionTest {

	@Autowired
	private SyncItemIndex sync;

	@MockitoBean
	private ItemSearch itemSearch;

	@Test
	void rebuildCallsTheIndexOutsideAnyTransaction() {
		List<Boolean> inTransaction = new ArrayList<>();
		List<ItemDto> added = new ArrayList<>();
		Answer<Void> record = call -> {
			inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
			return null;
		};
		when(itemSearch.count()).thenAnswer(call -> {
			record.answer(call);
			return OptionalLong.empty();
		});
		doAnswer(record).when(itemSearch).checkEmbeddings();
		doAnswer(record).when(itemSearch).recreate();
		doAnswer(call -> {
			added.addAll(call.getArgument(0));
			return record.answer(call);
		}).when(itemSearch).add(any());

		sync.sync();

		assertThat(inTransaction).containsExactly(false, false, false, false);
		assertThat(added).extracting(ItemDto::name).containsExactly("fire", "water", "earth", "air");
		assertThat(added).extracting(ItemDto::tags)
				.containsExactly(List.of("hot"), List.of("fluid"), List.of("solid"), List.of("gas"));
	}

}
