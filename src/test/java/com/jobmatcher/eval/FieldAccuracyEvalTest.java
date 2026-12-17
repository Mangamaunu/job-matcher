package com.jobmatcher.eval;

import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.eval.RecordedAnswers.ReplayingChatModel;
import com.jobmatcher.testsupport.TestPrompts;
import com.jobmatcher.vacancy.StructuredOutputMode;
import com.jobmatcher.vacancy.VacancyParser;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Offline field-level accuracy eval: replays the recorded model answers through the real {@link VacancyParser}
 * (validation and retry included) and scores the results, without the network. Writes {@code target/eval-report.md}.
 * The recordings come from {@link LiveFieldAccuracyEvalTest}.
 */
class FieldAccuracyEvalTest {

	@Test
	void scoresRecordedAnswersAgainstLabels() {
		List<EvalCase> cases = EvalDataset.load();
		assertThat(cases).filteredOn(evalCase -> RecordedAnswers.load(evalCase.name()) == null)
			.extracting(EvalCase::name)
			.as("vacancies without a recording; record them with the live eval and -Deval.record=true")
			.isEmpty();
		Map<String, String> notReplayed = new LinkedHashMap<>();

		FieldAccuracyReport report;
		try (ValidatorFactory validatorFactory = Validation.buildDefaultValidatorFactory()) {
			report = FieldAccuracyEval.run(cases, evalCase -> {
				RecordedAnswers recording = Objects.requireNonNull(RecordedAnswers.load(evalCase.name()));
				ReplayingChatModel model = recording.replay();
				VacancyParser parser = new VacancyParser(ChatClient.builder(model), TestPrompts.load(),
						validatorFactory.getValidator(), StructuredOutputMode.NATIVE);
				try {
					return parser.parse(evalCase.text());
				}
				finally {
					if (model.calls() != recording.answers().size()) {
						notReplayed.put(evalCase.name(),
								model.calls() + " of " + recording.answers().size() + " answers used");
					}
				}
			});
		}
		FieldAccuracyEval.publish(report);

		assertThat(report.vacancies()).isEqualTo(cases.size());
		assertThat(notReplayed).as("recordings the parser didn't use in full; record the eval again").isEmpty();
		assertThat(report.overall()).as("overall accuracy; see %s", FieldAccuracyEval.REPORT_FILE)
			.isGreaterThanOrEqualTo(FieldAccuracyEval.MIN_OVERALL_ACCURACY);
	}
}
