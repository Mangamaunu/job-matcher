package com.jobmatcher.experiment;

import com.jobmatcher.eval.EvalDataset;
import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.experiment.SalaryHallucinations.InventedAmount;
import com.jobmatcher.experiment.SalaryHallucinations.Part;
import com.jobmatcher.vacancy.Salary;
import com.jobmatcher.vacancy.SalaryPeriod;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.WorkFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class SalaryHallucinationsTest {

	private static final String TEXT = "We raised €70k in seed funding and are hiring a backend engineer.";

	@Test
	void noSalaryInLabelOrParse() {
		SalaryHallucinations result = SalaryHallucinations.of(vacancy(null), vacancy(null), TEXT);

		assertThat(result).isEqualTo(SalaryHallucinations.NONE);
	}

	@Test
	void salaryWithAllPartsEmptyIsNotInvented() {
		SalaryHallucinations result = SalaryHallucinations.of(vacancy(null),
				vacancy(new Salary(null, null, null, null)), TEXT);

		assertThat(result).isEqualTo(SalaryHallucinations.NONE);
	}

	@Test
	void inventedAmountFoundInTheTextAsThousandsWithK() {
		SalaryHallucinations result = SalaryHallucinations.of(vacancy(null),
				vacancy(new Salary(new BigDecimal("70000"), null, "EUR", null)), TEXT);

		assertThat(result.inventedSalary()).isTrue();
		assertThat(result.inventedParts()).containsExactlyInAnyOrder(Part.MIN, Part.CURRENCY);
		assertThat(result.inventedAmounts()).containsExactly(new InventedAmount(Part.MIN, new BigDecimal("70000"), true));
	}

	@Test
	void inventedAmountNotInTheText() {
		SalaryHallucinations result = SalaryHallucinations.of(vacancy(null),
				vacancy(new Salary(new BigDecimal("60000"), new BigDecimal("80000"), "EUR", SalaryPeriod.YEAR)), TEXT);

		assertThat(result.inventedSalary()).isTrue();
		assertThat(result.inventedParts()).containsExactlyInAnyOrder(Part.values());
		assertThat(result.inventedAmounts()).containsExactly(
				new InventedAmount(Part.MIN, new BigDecimal("60000"), false),
				new InventedAmount(Part.MAX, new BigDecimal("80000"), false));
	}

	@Test
	void guessedCurrencyWithCorrectAmountsIsAnInventedPartButNotAnInventedSalary() {
		Salary label = new Salary(new BigDecimal("45000"), new BigDecimal("55000"), null, SalaryPeriod.YEAR);
		Salary parsed = new Salary(new BigDecimal("45000"), new BigDecimal("55000"), "EUR", SalaryPeriod.YEAR);

		SalaryHallucinations result = SalaryHallucinations.of(vacancy(label), vacancy(parsed), "45,000 - 55,000 p.a.");

		assertThat(result.inventedSalary()).isFalse();
		assertThat(result.inventedParts()).containsExactly(Part.CURRENCY);
		assertThat(result.inventedAmounts()).isEmpty();
	}

	@Test
	void partLeftOutOfTheParseIsNotInvented() {
		Salary label = new Salary(new BigDecimal("45000"), null, "EUR", null);

		SalaryHallucinations result = SalaryHallucinations.of(vacancy(label), vacancy(null), TEXT);

		assertThat(result).isEqualTo(SalaryHallucinations.NONE);
	}

	@Test
	void failedParseInventsNothing() {
		assertThat(SalaryHallucinations.of(vacancy(null), null, TEXT)).isEqualTo(SalaryHallucinations.NONE);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			70000 | Salary 70000 EUR                | true
			70000 | Salary 70000EUR                 | true
			70000 | from 70,000 to 90,000.          | true
			70000 | from 70.000 €                   | true
			70000 | from 70 000 €                   | true
			70000 | from 70 000 €              | true
			70000 | up to €70K a year               | true
			70000 | budget of 170,000               | false
			70000 | raised 1,070,000                | false
			70000 | about 700000 users              | false
			70000 | 70000.5 hours                   | false
			70000 | 70000.05 hours                  | false
			70000 | from 70,000.00 EUR              | true
			5100  | salary: 5.100.00 - 6.800.00 EUR | true
			70000 | 70 people                       | false
			70    | 70 EUR per hour                 | true
			70    | 70k                             | false
			70    | 70 000                          | false
			45.5  | 45,50 EUR per hour              | true
			45.5  | 45.55 EUR per hour              | false
			45.5  | 45,5 EUR per hour               | true
			45.50 | 45.5 EUR per hour               | true
			""")
	void findsAmountsAsTheyAreWritten(BigDecimal amount, String text, boolean found) {
		assertThat(SalaryHallucinations.inText(amount, text)).isEqualTo(found);
	}

	@Test
	void findsEveryLabelledAmountInItsVacancyText() {
		List<EvalCase> withSalary = EvalDataset.load().stream().filter(evalCase -> evalCase.expected().salary() != null)
			.toList();

		assertThat(withSalary).hasSize(4).allSatisfy(evalCase -> {
			Salary salary = evalCase.expected().salary();
			assertThat(Stream.of(salary.min(), salary.max()).filter(Objects::nonNull))
				.as(evalCase.name())
				.isNotEmpty()
				.allMatch(amount -> SalaryHallucinations.inText(amount, evalCase.text()));
		});
	}

	@Test
	void copiesItsCollections() {
		List<InventedAmount> amounts = new ArrayList<>();
		SalaryHallucinations result = new SalaryHallucinations(false, EnumSet.of(Part.MIN), amounts);

		amounts.add(new InventedAmount(Part.MIN, BigDecimal.ONE, false));

		assertThat(result.inventedAmounts()).isEmpty();
	}

	private static Vacancy vacancy(Salary salary) {
		return new Vacancy("Backend Engineer", "Acme", null, WorkFormat.REMOTE, null, salary, List.of("Java"), List.of(),
				List.of(), null);
	}
}
