package fullclanker.alchemist.config;

import fullclanker.alchemist.AlchemistApplication;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ItemSearchConfigTest {

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"-0.1 | 0.44 | search.min-score must be between 0 and 1, got -0.1",
			"1.01 | 0.44 | search.min-score must be between 0 and 1, got 1.01",
			"NaN  | 0.44 | search.min-score must be between 0 and 1, got NaN",
			"0.32 | -0.1 | search.similar-min-score must be between 0 and 1, got -0.1",
			"0.32 | 1.01 | search.similar-min-score must be between 0 and 1, got 1.01",
			"0.32 | NaN  | search.similar-min-score must be between 0 and 1, got NaN",
			"0.44 | 0.32 | search.similar-min-score (0.32) must be at least search.min-score (0.44)"})
	void badScoreStopsStartup(String minScore, String similarMinScore, String message) {
		assertThatThrownBy(() -> new SpringApplicationBuilder(AlchemistApplication.class)
				.run("--server.port=0", "--search.min-score=" + minScore, "--search.similar-min-score=" + similarMinScore)
				.close())
				.hasRootCauseMessage(message);
	}

	@ParameterizedTest
	@CsvSource({"0, 0", "0, 1", "0.32, 0.44", "0.5, 0.5", "1, 1"})
	void scoresFromZeroToOneWithSimilarAtLeastSearchAreAccepted(double minScore, double similarMinScore) {
		assertThatCode(() -> new ItemSearchConfig(minScore, similarMinScore)).doesNotThrowAnyException();
	}

}
