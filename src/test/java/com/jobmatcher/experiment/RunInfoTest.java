package com.jobmatcher.experiment;

import com.jobmatcher.eval.FieldComparator;
import com.jobmatcher.vacancy.Attempt;
import com.jobmatcher.vacancy.AttemptResult;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.WorkFormat;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class RunInfoTest {

	private static final LocalDateTime START = LocalDateTime.of(2026, 12, 17, 9, 5, 30);

	private static final Vacancy VACANCY = new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null, null,
			List.of("Python"), List.of(), List.of(), null);

	private static final List<ParseRecord> RECORDS = List.of(
			record(List.of("{}"), 1_000_000, 100_000, null),
			record(List.of("{\"title\":\"\"}", "{}"), 2_500_000, 300_000, null),
			record(List.of(), 0, 0, "AnthropicIoException: connection reset"));

	@Test
	void describesTheRunAndItsCost() {
		String markdown = info("claude-sonnet-5-5", "abc123", false).toMarkdown();

		assertThat(markdown).contains("- Model: claude-sonnet-5-5")
			.contains("- Started: 2026-12-17T09:05:30")
			.contains("- Duration: 21 min 4 s")
			.contains("- Commit: abc123\n")
			.contains("- Command: `./mvnw test -Dsurefire.excludedGroups= -Dgroups=experiment "
					+ "-Dexperiment.variants=baseline,no-rule -Dexperiment.runs=1`")
			.contains("- Parses: 3")
			.contains("- Model answers: 3 (1 parses needed a second attempt)")
			.contains("- API errors left after the retry: 1")
			.contains("- Input tokens: 3,500,000")
			.contains("- Output tokens: 400,000")
			.contains("- Cost: $11.00 (input $2.00, output $10.00 per million tokens)");
	}

	@Test
	void notesUncommittedChangesAndUnknownCommit() {
		assertThat(info("claude-sonnet-5-5", "abc123", true).toMarkdown())
			.contains("- Commit: abc123 with uncommitted changes");
		assertThat(info("claude-sonnet-5-5", null, false).toMarkdown()).contains("- Commit: unknown");
	}

	@Test
	void hasNoCostForAModelWithoutAPrice() {
		assertThat(info("claude-unknown-1", "abc123", false).toMarkdown())
			.contains("- Cost: unknown: no price for claude-unknown-1");
	}

	@Test
	void formatsTheSameWhateverTheDefaultLocale() {
		Locale before = Locale.getDefault();
		try {
			Locale.setDefault(Locale.GERMANY);

			assertThat(info("claude-sonnet-5-5", "abc123", false).toMarkdown()).contains("3,500,000")
				.contains("$11.00");
		}
		finally {
			Locale.setDefault(before);
		}
	}

	private static RunInfo info(String model, String commit, boolean dirty) {
		return new RunInfo(model, START, Duration.ofSeconds(21 * 60 + 4), commit, dirty,
				RunInfo.command(ExperimentSettings.parse("baseline,no-rule", "1")), RECORDS);
	}

	private static ParseRecord record(List<String> answers, int inputTokens, int outputTokens, String apiError) {
		List<Attempt> attempts = apiError != null ? List.of()
				: answers.size() == 1 ? List.of(new Attempt(1, AttemptResult.VALID, List.of()))
						: List.of(new Attempt(1, AttemptResult.INVALID, List.of("title: must not be blank")),
								new Attempt(2, AttemptResult.VALID, List.of()));
		Vacancy parsed = apiError != null ? null : VACANCY;
		return new ParseRecord("baseline", 1, "01-alpha", attempts, parsed, answers, false, apiError, 1000,
				inputTokens, outputTokens, parsed == null ? null : FieldComparator.compare(VACANCY, parsed),
				SalaryHallucinations.NONE, List.of());
	}
}
