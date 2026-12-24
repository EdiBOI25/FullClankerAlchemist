package fullclanker.alchemist.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class CombineConfig {

	/** Stops startup when the daily limit is below 1. */
	public CombineConfig(@Value("${combine.max-new-pairs-per-day}") int maxNewPairsPerDay) {
		if (maxNewPairsPerDay < 1) {
			throw new IllegalStateException("MAX_NEW_PAIRS_PER_DAY (combine.max-new-pairs-per-day) must be at least 1, got "
					+ maxNewPairsPerDay);
		}
	}

	/** Tells the day new pairs are counted for. */
	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

}
