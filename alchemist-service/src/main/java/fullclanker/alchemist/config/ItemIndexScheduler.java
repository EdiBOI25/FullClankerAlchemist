package fullclanker.alchemist.config;

import fullclanker.alchemist.domain.port.in.SyncItemIndex;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Runs the item index sync once the app is ready, then every interval. */
@Component
public class ItemIndexScheduler implements DisposableBean {

	private final SyncItemIndex sync;
	private final boolean enabled;
	private final Duration interval;
	private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();

	public ItemIndexScheduler(SyncItemIndex sync, @Value("${item-index.sync.enabled}") boolean enabled,
			@Value("${item-index.sync.interval}") Duration interval) {
		if (interval.isNegative() || interval.isZero()) {
			throw new IllegalStateException("item-index.sync.interval must be positive, got " + interval);
		}
		this.sync = sync;
		this.enabled = enabled;
		this.interval = interval;
		scheduler.setThreadNamePrefix("item-index-");
		scheduler.initialize();
	}

	@EventListener(ApplicationReadyEvent.class)
	public void start() {
		if (enabled) {
			scheduler.scheduleWithFixedDelay(sync::sync, interval);
		}
	}

	@Override
	public void destroy() {
		// Shortcut: interrupts a running rebuild (one WARN); wait for it if restarts mid-rebuild matter
		scheduler.shutdown();
	}

}
