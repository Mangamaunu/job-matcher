package com.jobmatcher.experiment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ExperimentSettingsTest {

	@Test
	void defaultsToTheFullExperiment() {
		ExperimentSettings settings = ExperimentSettings.parse(String.join(",", ExperimentSettings.VARIANTS),
				ExperimentSettings.DEFAULT_RUNS);

		assertThat(settings.variants()).containsExactly("baseline", "prompt", "few-shot", "no-rule");
		assertThat(settings.runs()).isEqualTo(3);
	}

	@Test
	void keepsTheGivenOrderAndIgnoresSpaces() {
		ExperimentSettings settings = ExperimentSettings.parse(" no-rule , baseline,", " 1 ");

		assertThat(settings.variants()).containsExactly("no-rule", "baseline");
		assertThat(settings.runs()).isOne();
	}

	@Test
	void rejectsUnknownVariantAndListsTheKnownOnes() {
		assertThatIllegalArgumentException().isThrownBy(() -> ExperimentSettings.parse("baseline,fewshot", "1"))
			.withMessageContaining("[fewshot]")
			.withMessageContaining(ExperimentSettings.VARIANTS.toString());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			''                | 1   | empty
			' , '             | 1   | empty
			baseline,baseline | 1   | twice
			baseline          | 0   | at least 1
			baseline          | -2  | at least 1
			baseline          | two | not a whole number
			baseline          | ''  | not a whole number
			""")
	void rejectsInvalidValues(String variants, String runs, String message) {
		assertThatIllegalArgumentException().isThrownBy(() -> ExperimentSettings.parse(variants, runs))
			.withMessageContaining(message);
	}

	@Test
	void copiesTheVariantList() {
		List<String> names = new ArrayList<>(List.of("baseline"));
		ExperimentSettings settings = new ExperimentSettings(names, 1);

		names.add("prompt");

		assertThat(settings.variants()).containsExactly("baseline");
	}
}
