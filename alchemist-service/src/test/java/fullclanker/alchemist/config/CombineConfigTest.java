package fullclanker.alchemist.config;

import fullclanker.alchemist.AlchemistApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CombineConfigTest {

	@ParameterizedTest
	@ValueSource(ints = {0, -1})
	void aLimitBelowOneStopsStartup(int limit) {
		assertThatThrownBy(() -> new SpringApplicationBuilder(AlchemistApplication.class)
				.run("--server.port=0", "--combine.max-new-pairs-per-day=" + limit)
				.close())
				.hasRootCauseMessage("MAX_NEW_PAIRS_PER_DAY (combine.max-new-pairs-per-day) must be at least 1, got " + limit);
	}

	@Test
	void aLimitOfOneIsAccepted() {
		assertThatCode(() -> new CombineConfig(1)).doesNotThrowAnyException();
	}

}
