package com.jobmatcher.eval;

import com.jobmatcher.eval.RecordedAnswers.RecordingChatModel;
import com.jobmatcher.prompt.Prompts;
import com.jobmatcher.vacancy.StructuredOutputMode;
import com.jobmatcher.vacancy.VacancyParser;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Live field-level accuracy eval against the real model. Excluded from the normal build; run it with
 * <pre>{@code ANTHROPIC_API_KEY=... ./mvnw test -Dsurefire.excludedGroups= -Dgroups=eval}</pre>
 * and add {@code -Deval.record=true} to save the answers to {@code src/test/resources/eval/recorded} for
 * {@link FieldAccuracyEvalTest}. The model settings repeat those in {@code src/main/resources/application.yml}, since
 * the test {@code application.yml} replaces it.
 */
@Tag("eval")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = { "spring.ai.anthropic.api-key=${ANTHROPIC_API_KEY}",
				"spring.ai.anthropic.chat.model=${ANTHROPIC_MODEL:claude-sonnet-5-5}",
				"spring.ai.anthropic.chat.max-tokens=4096" })
class LiveFieldAccuracyEvalTest {

	@Autowired
	private ChatModel chatModel;

	@Autowired
	private Prompts prompts;

	@Autowired
	private Validator validator;

	@Test
	void scoresLiveAnswersAgainstLabels() {
		boolean record = Boolean.getBoolean("eval.record");
		String today = LocalDate.now().toString();
		List<EvalDataset.EvalCase> cases = EvalDataset.load();

		FieldAccuracyReport report = FieldAccuracyEval.run(cases, evalCase -> {
			RecordingChatModel model = new RecordingChatModel(chatModel);
			VacancyParser parser = new VacancyParser(ChatClient.builder(model), prompts, validator,
					StructuredOutputMode.NATIVE);
			try {
				return parser.parse(evalCase.text());
			}
			finally {
				RecordedAnswers recording = model.recording(today);
				if (record && !recording.answers().isEmpty()) {
					recording.save(evalCase.name());
				}
			}
		});
		FieldAccuracyEval.publish(report);

		assertThat(report.vacancies()).isEqualTo(cases.size());
		assertThat(report.overall()).as("overall accuracy; see %s", FieldAccuracyEval.REPORT_FILE)
			.isGreaterThanOrEqualTo(FieldAccuracyEval.MIN_OVERALL_ACCURACY);
	}
}
