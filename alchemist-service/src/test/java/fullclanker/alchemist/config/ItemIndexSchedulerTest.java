package fullclanker.alchemist.config;

import fullclanker.alchemist.domain.port.in.SyncItemIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

class ItemIndexSchedulerTest {

	private final SyncItemIndex sync = mock(SyncItemIndex.class);

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withInitializer(context -> context.getBeanFactory()
					.setConversionService(ApplicationConversionService.getSharedInstance()))
			.withBean(SyncItemIndex.class, () -> sync)
			.withUserConfiguration(ItemIndexScheduler.class)
			.withPropertyValues("item-index.sync.interval=50ms");

	@Test
	void syncStartsOnceTheAppIsReadyThenRepeats() {
		runner.withPropertyValues("item-index.sync.enabled=true").run(context -> {
			verify(sync, after(300).never()).sync();

			context.publishEvent(ready(context));

			verify(sync, timeout(2000).atLeast(3)).sync();
		});
	}

	@Test
	void disabledSyncNeverRuns() {
		runner.withPropertyValues("item-index.sync.enabled=false").run(context -> {
			context.publishEvent(ready(context));

			verify(sync, after(300).never()).sync();
		});
	}

	@Test
	void aFailedRunDoesNotStopTheNext() {
		doThrow(new IllegalStateException("boom")).doNothing().when(sync).sync();

		runner.withPropertyValues("item-index.sync.enabled=true").run(context -> {
			context.publishEvent(ready(context));

			verify(sync, timeout(2000).atLeast(2)).sync();
		});
	}

	@ParameterizedTest
	@CsvSource({"0s, PT0S", "-1s, PT-1S"})
	void nonPositiveIntervalStopsStartupEvenWhenDisabled(String interval, String shown) {
		runner.withPropertyValues("item-index.sync.enabled=false", "item-index.sync.interval=" + interval)
				.run(context -> assertThat(context).getFailure()
						.hasRootCauseMessage("item-index.sync.interval must be positive, got " + shown));
	}

	private static ApplicationReadyEvent ready(AssertableApplicationContext context) {
		return new ApplicationReadyEvent(new SpringApplication(), new String[0], context, Duration.ZERO);
	}

}
