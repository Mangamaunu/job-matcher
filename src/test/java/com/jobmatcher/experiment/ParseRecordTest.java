package com.jobmatcher.experiment;

import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.eval.FieldComparator.Field;
import com.jobmatcher.eval.RecordedAnswers.Call;
import com.jobmatcher.experiment.SalaryHallucinations.InventedAmount;
import com.jobmatcher.experiment.SalaryHallucinations.Part;
import com.jobmatcher.vacancy.Attempt;
import com.jobmatcher.vacancy.AttemptResult;
import com.jobmatcher.vacancy.Salary;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.WorkFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ParseRecordTest {

	private static final Vacancy LABEL = new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null, null,
			List.of("Python"), List.of(), List.of(), null);

	private static final EvalCase CASE = new EvalCase("01-alpha", "Backend role, salary up to €70k.", LABEL);

	private static final ExampleBorrowings BORROWINGS = new ExampleBorrowings(
			List.of(new Vacancy("Example", "Example Co", null, WorkFormat.REMOTE, null, null, List.of("Kubernetes"),
					List.of(), List.of(), null)));

	private static final List<Attempt> VALID = List.of(new Attempt(1, AttemptResult.VALID, List.of()));

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			'```json\\n{}\\n```'   | true
			'  \\n```\\n{}\\n```'  | true
			'{}'                    | false
			'{"note":"```"}'        | false
			""")
	void fencedLooksAtTheStartOfTheFirstAnswer(String first, boolean fenced) {
		ParseRecord record = record(LABEL, List.of(first.replace("\\n", "\n"), "```second```"));

		assertThat(record.fenced()).isEqualTo(fenced);
	}

	@Test
	void notFencedWithoutAnswers() {
		assertThat(record(null, List.of()).fenced()).isFalse();
	}

	@Test
	void comparesTheParsedVacancyWithTheLabel() {
		Vacancy parsed = new Vacancy("AI Engineer", "Acme", null, WorkFormat.HYBRID, null, null, List.of("Python"),
				List.of(), List.of(), null);

		ParseRecord record = record(parsed, List.of("{}"));

		assertThat(record.comparison()).isNotNull();
		assertThat(record.comparison().score(Field.WORK_FORMAT).correct()).isFalse();
		assertThat(record.comparison().score(Field.TITLE).correct()).isTrue();
	}

	@Test
	void recordsTheSalaryTheParseInvents() {
		Vacancy parsed = new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null,
				new Salary(null, new BigDecimal("70000"), "EUR", null), List.of("Python"), List.of(), List.of(), null);

		ParseRecord record = record(parsed, List.of("{}"));

		assertThat(record.salary().inventedSalary()).isTrue();
		assertThat(record.salary().inventedAmounts())
			.containsExactly(new InventedAmount(Part.MAX, new BigDecimal("70000"), true));
	}

	@Test
	void inventsNoSalaryWithoutAParsedVacancy() {
		assertThat(record(null, List.of("{}")).salary()).isEqualTo(SalaryHallucinations.NONE);
	}

	@Test
	void recordsNamesBorrowedFromTheExamples() {
		Vacancy parsed = new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null, null,
				List.of("Python", "Kubernetes"), List.of(), List.of(), null);

		assertThat(record(parsed, List.of("{}")).borrowed()).containsExactly("Kubernetes");
		assertThat(record(LABEL, List.of("{}")).borrowed()).isEmpty();
	}

	@Test
	void hasNoComparisonWithoutAParsedVacancy() {
		assertThat(record(null, List.of("{}")).comparison()).isNull();
	}

	@Test
	void sumsTokensAndCallTimesOverAttempts() {
		List<Call> calls = List.of(new Call("{}", 1200, 300, 4000), new Call("{}", 1500, 250, 3500));

		ParseRecord record = ParseRecord.of("baseline", 1, CASE, VALID, LABEL, calls, null, 9000, BORROWINGS);

		assertThat(record.answers()).containsExactly("{}", "{}");
		assertThat(record.inputTokens()).isEqualTo(2700);
		assertThat(record.outputTokens()).isEqualTo(550);
		assertThat(record.latencyMs()).isEqualTo(7500);
	}

	@Test
	void takesTheWholeParseTimeAfterAnApiError() {
		List<Call> calls = List.of(new Call("{}", 1200, 300, 4000));

		ParseRecord record = ParseRecord.of("baseline", 1, CASE, List.of(), null, calls,
				"AnthropicIoException: connection reset", 9000, BORROWINGS);

		assertThat(record.latencyMs()).isEqualTo(9000);
		assertThat(record.inputTokens()).isEqualTo(1200);
	}

	@Test
	void copiesTheLists() {
		List<Attempt> attempts = new ArrayList<>(VALID);
		ParseRecord record = ParseRecord.of("baseline", 1, CASE, attempts, LABEL, List.of(), null, 10, BORROWINGS);

		attempts.add(new Attempt(2, AttemptResult.VALID, List.of()));

		assertThat(record.attempts()).containsExactlyElementsOf(VALID);
	}

	private static ParseRecord record(Vacancy parsed, List<String> answers) {
		List<Call> calls = answers.stream().map(text -> new Call(text, 0, 0, 0)).toList();
		return ParseRecord.of("baseline", 1, CASE, VALID, parsed, calls, null, 10, BORROWINGS);
	}
}
