package com.jobmatcher.experiment;

import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.eval.RecordedAnswers.Call;
import com.jobmatcher.vacancy.Attempt;
import com.jobmatcher.vacancy.AttemptResult;
import com.jobmatcher.vacancy.LanguageRequirement;
import com.jobmatcher.vacancy.Salary;
import com.jobmatcher.vacancy.SalaryPeriod;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.WorkFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExperimentResultsTest {

	private static final LocalDateTime START = LocalDateTime.of(2026, 12, 17, 9, 5, 30);

	private static final Vacancy LABEL = new Vacancy("AI Engineer", "Acme", "Madrid", WorkFormat.HYBRID, null, null,
			List.of("Python"), List.of("Kubernetes"), List.of(new LanguageRequirement("English", "C1")), null);

	/** Has a salary the label doesn't, so the record carries salary parts, amounts and a borrowed name. */
	private static final Vacancy PARSED = new Vacancy("AI Engineer", "Acme", "Madrid", WorkFormat.HYBRID, null,
			new Salary(new BigDecimal("70000"), null, "EUR", SalaryPeriod.YEAR), List.of("Python", "Node.js"),
			List.of("Kubernetes"), List.of(new LanguageRequirement("English", "C1")), true);

	private static final ExampleBorrowings BORROWINGS = new ExampleBorrowings(List.of(new Vacancy("Example",
			"Example Co", null, WorkFormat.REMOTE, null, null, List.of("Node.js"), List.of(), List.of(), null)));

	@TempDir
	private Path root;

	@Test
	void namesTheFolderAfterTheStartAndNeverReusesIt() {
		ExperimentResults first = ExperimentResults.create(root, START);
		ExperimentResults second = ExperimentResults.create(root, START.plusSeconds(10));
		ExperimentResults third = ExperimentResults.create(root, START.plusSeconds(20));

		assertThat(first.folder()).isEqualTo(root.resolve("2026-12-17-0905")).isDirectory();
		assertThat(second.folder()).isEqualTo(root.resolve("2026-12-17-0905-2")).isDirectory();
		assertThat(third.folder()).isEqualTo(root.resolve("2026-12-17-0905-3")).isDirectory();
	}

	@Test
	void appendsOneLinePerRecordAndReadsThemBackUnchanged() throws IOException {
		ExperimentResults results = ExperimentResults.create(root, START);
		ParseRecord valid = record("baseline", 1, "01-alpha", PARSED, null);
		ParseRecord failed = record("baseline", 1, "02-beta", null, null);

		results.append(valid);
		results.append(failed);

		Path parses = results.folder().resolve(ExperimentResults.PARSES);
		assertThat(Files.readAllLines(parses)).hasSize(2);
		assertThat(ExperimentResults.read(parses)).containsExactly(valid, failed);
		assertThat(valid.salary().inventedAmounts()).isNotEmpty();
		assertThat(valid.borrowed()).containsExactly("Node.js");
	}

	@Test
	void readKeepsTheRetryInPlaceOfTheFailure() {
		ExperimentResults results = ExperimentResults.create(root, START);
		ParseRecord failed = record("baseline", 1, "01-alpha", null, "AnthropicIoException: connection reset");
		ParseRecord other = record("baseline", 1, "02-beta", PARSED, null);
		ParseRecord retried = record("baseline", 1, "01-alpha", PARSED, null);

		results.append(failed);
		results.append(other);
		results.append(retried);

		assertThat(ExperimentResults.read(results.folder().resolve(ExperimentResults.PARSES)))
			.containsExactly(retried, other);
	}

	@Test
	void writesAFieldReportPerVariantAndRun() throws IOException {
		ExperimentResults results = ExperimentResults.create(root, START);

		results.writeFieldReports(List.of(record("baseline", 1, "01-alpha", PARSED, null),
				record("baseline", 1, "02-beta", null, null), record("baseline", 2, "01-alpha", PARSED, null),
				record("prompt", 1, "01-alpha", null, "AnthropicIoException: connection reset")));

		assertThat(results.folder()).isDirectoryContaining("glob:**/baseline-run1.md")
			.isDirectoryContaining("glob:**/baseline-run2.md")
			.isDirectoryContaining("glob:**/prompt-run1.md");
		assertThat(Files.readString(results.folder().resolve("baseline-run1.md"))).contains("Vacancies: 2 (1 failed")
			.contains("invalid answer: title: must not be blank");
		assertThat(Files.readString(results.folder().resolve("prompt-run1.md")))
			.contains("API error: AnthropicIoException: connection reset");
	}

	private static ParseRecord record(String variant, int run, String vacancy, Vacancy parsed, String apiError) {
		EvalCase evalCase = new EvalCase(vacancy, "AI Engineer at Acme in Madrid, Python, English C1.", LABEL);
		List<Attempt> attempts = apiError != null ? List.of()
				: parsed != null ? List.of(new Attempt(1, AttemptResult.VALID, List.of()))
						: List.of(new Attempt(1, AttemptResult.INVALID, List.of("title: must not be blank")),
								new Attempt(2, AttemptResult.INVALID, List.of("title: must not be blank")));
		List<Call> calls = attempts.stream().map(attempt -> new Call("{\"title\":\"\"}", 1500, 200, 4000)).toList();
		return ParseRecord.of(variant, run, evalCase, attempts, parsed, calls, apiError, 9000, BORROWINGS);
	}
}
