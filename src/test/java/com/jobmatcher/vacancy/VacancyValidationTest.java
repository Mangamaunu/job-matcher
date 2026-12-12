package com.jobmatcher.vacancy;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class VacancyValidationTest {

	private static ValidatorFactory factory;

	private static Validator validator;

	@BeforeAll
	static void createValidator() {
		factory = Validation.buildDefaultValidatorFactory();
		validator = factory.getValidator();
	}

	@AfterAll
	static void closeValidator() {
		factory.close();
	}

	@Test
	void acceptsFullyFilledVacancy() {
		assertThat(validator.validate(validVacancy())).isEmpty();
	}

	@Test
	void acceptsVacancyWithEveryNullableFieldNull() {
		Vacancy vacancy = new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null, null, List.of(), List.of(),
				List.of(), null);

		assertThat(validator.validate(vacancy)).isEmpty();
	}

	@Test
	void acceptsSalaryWithOnlySomeFieldsStated() {
		Salary onlyMin = new Salary(new BigDecimal("60000"), null, null, null);

		assertThat(validator.validate(withSalary(onlyMin))).isEmpty();
	}

	@Test
	void acceptsSalaryWithEqualBounds() {
		Salary fixed = new Salary(new BigDecimal("70000"), new BigDecimal("70000"), "EUR", SalaryPeriod.YEAR);

		assertThat(validator.validate(withSalary(fixed))).isEmpty();
	}

	@Test
	void rejectsBlankTitleAndCompany() {
		Vacancy vacancy = new Vacancy(" ", "", "Barcelona", WorkFormat.HYBRID, Grade.SENIOR, null, List.of(),
				List.of(), List.of(), null);

		assertThat(paths(validator.validate(vacancy))).containsExactlyInAnyOrder("title", "company");
	}

	@Test
	void rejectsMissingWorkFormatAndLists() {
		Vacancy vacancy = new Vacancy("AI Engineer", "Acme", null, null, null, null, null, null, null, null);

		assertThat(paths(validator.validate(vacancy))).containsExactlyInAnyOrder("workFormat", "requiredSkills",
				"niceToHaveSkills", "languages");
	}

	@Test
	void rejectsBlankSkillInsideList() {
		Vacancy vacancy = new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null, null,
				List.of("Java", " "), List.of(""), List.of(), null);

		assertThat(paths(validator.validate(vacancy))).containsExactlyInAnyOrder("requiredSkills[1].<list element>",
				"niceToHaveSkills[0].<list element>");
	}

	@Test
	void rejectsLanguageRequirementWithBlankLanguage() {
		Vacancy vacancy = new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null, null, List.of(),
				List.of(), List.of(new LanguageRequirement("English", "C1"), new LanguageRequirement(" ", "B2")),
				null);

		assertThat(paths(validator.validate(vacancy))).containsExactly("languages[1].language");
	}

	@Test
	void rejectsNegativeSalaryAmounts() {
		Salary negative = new Salary(new BigDecimal("-1"), new BigDecimal("-1"), "EUR", SalaryPeriod.MONTH);

		assertThat(paths(validator.validate(withSalary(negative)))).containsExactlyInAnyOrder("salary.min",
				"salary.max");
	}

	@Test
	void rejectsCurrencyThatIsNotIsoCode() {
		for (String currency : List.of("€", "eur", "EURO", "")) {
			Salary salary = new Salary(new BigDecimal("50000"), null, currency, SalaryPeriod.YEAR);

			assertThat(paths(validator.validate(withSalary(salary)))).as(currency).containsExactly("salary.currency");
		}
	}

	@Test
	void rejectsSalaryWithMinAboveMax() {
		Salary inverted = new Salary(new BigDecimal("80000"), new BigDecimal("60000"), "EUR", SalaryPeriod.YEAR);

		Set<ConstraintViolation<Vacancy>> violations = validator.validate(withSalary(inverted));

		assertThat(paths(violations)).containsExactly("salary");
		assertThat(violations).extracting(ConstraintViolation::getMessage)
			.containsExactly("min must not be greater than max");
	}

	private static Vacancy validVacancy() {
		return withSalary(new Salary(new BigDecimal("60000"), new BigDecimal("80000"), "EUR", SalaryPeriod.YEAR));
	}

	private static Vacancy withSalary(Salary salary) {
		return new Vacancy("Senior AI Engineer", "Acme", "Barcelona, Spain", WorkFormat.HYBRID, Grade.SENIOR, salary,
				List.of("Java", "Spring AI"), List.of("Kubernetes"), List.of(new LanguageRequirement("English", "C1")),
				true);
	}

	private static List<String> paths(Set<ConstraintViolation<Vacancy>> violations) {
		return violations.stream().map(violation -> violation.getPropertyPath().toString()).toList();
	}
}
