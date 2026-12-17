package com.jobmatcher.experiment;

import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.eval.FieldComparator;
import com.jobmatcher.vacancy.Attempt;
import com.jobmatcher.vacancy.AttemptResult;
import com.jobmatcher.vacancy.Salary;
import com.jobmatcher.vacancy.SalaryPeriod;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.WorkFormat;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static com.jobmatcher.vacancy.AttemptResult.INVALID;
import static com.jobmatcher.vacancy.AttemptResult.UNREADABLE;
import static com.jobmatcher.vacancy.AttemptResult.VALID;
import static org.assertj.core.api.Assertions.assertThat;

class ExperimentSummaryTest {

	private static final String TEXT = "We raised €70k. AI Engineer at Acme.";

	/** Has no salary in its label. */
	private static final EvalCase ALPHA = new EvalCase("01-alpha", TEXT, vacancy(null));

	private static final EvalCase BETA = new EvalCase("02-beta", TEXT,
			vacancy(new Salary(new BigDecimal("50000"), new BigDecimal("60000"), null, SalaryPeriod.YEAR)));

	private static final String BLANK_TITLE = "title: must not be blank";

	@Test
	void countsAttemptsPerVariantAndRun() {
		String markdown = summary(allRecords()).toMarkdown();

		assertThat(markdown).contains("| baseline | 1/4 (0 · 1) | 1/4 (1 · 0) | 1/4 (1 · 0) | 1/4 (0 · 1) | 1/4 (0 · 1) "
				+ "| 0/4 (0 · 0) | 75.0% (50.0%–100.0%) | 2.5 s | 2,500 |")
			.contains("| prompt | 0/2 (0) | 0/2 (0) | 0/2 (0) | 0/2 (0) | 0/2 (0) | 1/2 (1) | 50.0% | 1.5 s | 750 |");
	}

	@Test
	void listsValidationErrorsAndApiErrors() {
		String markdown = summary(allRecords()).toMarkdown();

		assertThat(markdown).contains("- baseline: `" + BLANK_TITLE + "` × 2, `Unrecognized token` × 1\n")
			.contains("- prompt: none\n")
			.contains("### API errors left after the retry\n\n- prompt, 01-alpha run 1: AnthropicIoException: reset\n");
	}

	@Test
	void comparesFieldsOnlyForVariantsThatRan() {
		String markdown = summary(allRecords()).toMarkdown();

		assertThat(markdown).contains("## 2. Zero-shot vs few-shot")
			.contains("| Field | baseline |\n|---|---:|\n")
			.contains("| title | 75.0% (50.0%–100.0%) |")
			.contains("| **Overall** | **75.0% (50.0%–100.0%)** |")
			.contains("| Failed parses | 1/4 (0 · 1) |")
			.contains("- baseline: `Node.js` × 1 (02-beta run 2)\n")
			.doesNotContain("few-shot |");
	}

	@Test
	void countsInventedSalaryOnlyOverVacanciesWithoutOne() {
		String markdown = summary(allRecords()).toMarkdown();

		assertThat(markdown).contains("without a salary in their label (1 in the dataset)")
			.contains("| baseline | 0/2 (0 · 0) | 0/4 (0 · 0) | 0/4 (0 · 0) | 0/4 (0 · 0) | 0/4 (0 · 0) | 0 | 0 |")
			.contains("| no-rule | 1/1 (1) | 1/2 (1) | 0/2 (0) | 2/2 (2) | 1/2 (1) | 1 | 0 | ")
			.contains("| no-rule | 01-alpha | 1 | min | 70000 | yes |")
			.contains("| no-rule | 01-alpha | 1 | currency | EUR |  |")
			.contains("| no-rule | 02-beta | 1 | currency | EUR |  |")
			.contains("| no-rule | 01-alpha | 1 | period | YEAR |  |");
	}

	@Test
	void leavesOutSectionsWithoutTheirVariants() {
		String markdown = summary(List.of(record("prompt", 1, BETA, List.of(VALID), BETA.expected(), null))).toMarkdown();

		assertThat(markdown).contains("## 1. Native structured output")
			.doesNotContain("## 2.")
			.doesNotContain("## 3.")
			.doesNotContain("| baseline |");
	}

	@Test
	void writesNoneWhenNothingWasInvented() {
		String markdown = summary(List.of(record("baseline", 1, ALPHA, List.of(VALID), ALPHA.expected(), null)))
			.toMarkdown();

		assertThat(markdown).contains("### Every invented part\n\nNone.")
			.contains("- baseline: none\n")
			.doesNotContain("API errors left");
	}

	private static ExperimentSummary summary(List<ParseRecord> records) {
		return ExperimentSummary.from(records, List.of(ALPHA, BETA));
	}

	/**
	 * baseline over 2 runs: run 1 parses both, beta after a fix; run 2 fails alpha twice (unreadable, then invalid)
	 * and fences beta, which also borrows a name. prompt over 1 run: an API error on alpha. no-rule over 1 run invents
	 * a salary for alpha and guesses beta's currency.
	 */
	private static List<ParseRecord> allRecords() {
		Vacancy inventedForAlpha = withSalary(ALPHA.expected(),
				new Salary(new BigDecimal("70000"), null, "EUR", SalaryPeriod.YEAR));
		Vacancy guessedForBeta = withSalary(BETA.expected(),
				new Salary(new BigDecimal("50000"), new BigDecimal("60000"), "EUR", SalaryPeriod.YEAR));
		List<ParseRecord> records = new ArrayList<>();
		records.add(timed(record("baseline", 1, ALPHA, List.of(VALID), ALPHA.expected(), null), 1000, 1000));
		records.add(timed(record("baseline", 1, BETA, List.of(INVALID, VALID), BETA.expected(), null), 2000, 2000));
		records.add(timed(record("baseline", 2, ALPHA, List.of(UNREADABLE, INVALID), null, null), 3000, 3000));
		ParseRecord fenced = timed(record("baseline", 2, BETA, List.of(VALID), BETA.expected(), null), 4000, 4000);
		records.add(new ParseRecord(fenced.variant(), fenced.run(), fenced.vacancy(), fenced.attempts(),
				fenced.parsed(), fenced.answers(), true, null, fenced.latencyMs(), fenced.inputTokens(),
				fenced.outputTokens(), fenced.comparison(), fenced.salary(), List.of("Node.js")));
		records.add(timed(record("prompt", 1, ALPHA, List.of(), null, "AnthropicIoException: reset"), 1000, 0));
		records.add(timed(record("prompt", 1, BETA, List.of(VALID), BETA.expected(), null), 2000, 1500));
		records.add(record("no-rule", 1, ALPHA, List.of(VALID), inventedForAlpha, null));
		records.add(record("no-rule", 1, BETA, List.of(VALID), guessedForBeta, null));
		return records;
	}

	private static ParseRecord record(String variant, int run, EvalCase evalCase, List<AttemptResult> results,
			Vacancy parsed, String apiError) {
		List<Attempt> attempts = new ArrayList<>();
		for (int index = 0; index < results.size(); index++) {
			AttemptResult result = results.get(index);
			List<String> errors = switch (result) {
				case VALID -> List.of();
				case INVALID -> List.of(BLANK_TITLE);
				case UNREADABLE -> List.of("Unrecognized token");
			};
			attempts.add(new Attempt(index + 1, result, errors));
		}
		return new ParseRecord(variant, run, evalCase.name(), attempts, parsed, List.of(), false, apiError, 0, 0, 0,
				parsed == null ? null : FieldComparator.compare(evalCase.expected(), parsed),
				SalaryHallucinations.of(evalCase.expected(), parsed, evalCase.text()), List.of());
	}

	private static ParseRecord timed(ParseRecord record, long latencyMs, int inputTokens) {
		return new ParseRecord(record.variant(), record.run(), record.vacancy(), record.attempts(), record.parsed(),
				record.answers(), record.fenced(), record.apiError(), latencyMs, inputTokens, 0, record.comparison(),
				record.salary(), record.borrowed());
	}

	private static Vacancy vacancy(Salary salary) {
		return new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null, salary, List.of("Python"), List.of(),
				List.of(), null);
	}

	private static Vacancy withSalary(Vacancy vacancy, Salary salary) {
		return new Vacancy(vacancy.title(), vacancy.company(), vacancy.location(), vacancy.workFormat(),
				vacancy.grade(), salary, vacancy.requiredSkills(), vacancy.niceToHaveSkills(), vacancy.languages(),
				vacancy.relocation());
	}
}
