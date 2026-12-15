package com.jobmatcher.eval;

import com.jobmatcher.eval.FieldComparator.Field;
import com.jobmatcher.eval.FieldComparator.FieldScore;
import com.jobmatcher.eval.FieldComparator.SetScore;
import com.jobmatcher.eval.FieldComparator.VacancyComparison;
import com.jobmatcher.vacancy.Grade;
import com.jobmatcher.vacancy.LanguageRequirement;
import com.jobmatcher.vacancy.Salary;
import com.jobmatcher.vacancy.SalaryPeriod;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.WorkFormat;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class FieldComparatorTest {

	private static final Vacancy LABEL = new Vacancy("Senior AI Engineer (B2B)", "Space Inch", "Barcelona, Spain",
			WorkFormat.HYBRID, Grade.SENIOR, salary("70000", "100000", "EUR", SalaryPeriod.YEAR),
			List.of("Python", "Node.js", "RAG", "Kubernetes"), List.of("C++", "LoRA"),
			List.of(new LanguageRequirement("English", "fluent")), true);

	@Test
	void identicalVacancyScoresOneOnEveryField() {
		VacancyComparison comparison = FieldComparator.compare(LABEL, LABEL);

		assertThat(comparison.scores()).extracting(FieldScore::field).containsExactly(Field.values());
		assertThat(comparison.scores()).allSatisfy(score -> assertThat(score.correct()).isTrue());
		assertThat(comparison.overall()).isEqualTo(1);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			Senior AI Engineer (B2B)   | true
			senior ai engineer - b2b   | true
			  Senior   AI Engineer B2B | true
			Senior AI Engineer         | false
			Senior AI Engineers (B2B)  | false
			""")
	void comparesTitleIgnoringCaseSpacingAndPunctuation(String title, boolean correct) {
		Vacancy parsed = new Builder(LABEL).title(title).build();

		assertThat(score(parsed, Field.TITLE).correct()).isEqualTo(correct);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "null", textBlock = """
			Barcelona, Spain              | true
			barcelona,spain               | true
			Barcelona                     | true
			Barcelona, Catalonia, Spain   | true
			Madrid, Spain                 | false
			Spain                         | false
			null                          | false
			""")
	void comparesLocationOrItsCity(@Nullable String location, boolean correct) {
		Vacancy parsed = new Builder(LABEL).location(location).build();

		assertThat(score(parsed, Field.LOCATION).correct()).isEqualTo(correct);
	}

	@Test
	void notStatedMatchesOnlyNotStated() {
		Vacancy label = new Builder(LABEL).location(null).grade(null).relocation(null).salary(null).build();
		Vacancy parsed = new Builder(label).location("Barcelona").grade(Grade.MIDDLE).relocation(false).build();

		assertThat(FieldComparator.compare(label, label).overall()).isEqualTo(1);
		assertThat(score(label, parsed, Field.LOCATION).correct()).isFalse();
		assertThat(score(label, parsed, Field.GRADE).correct()).isFalse();
		assertThat(score(label, parsed, Field.RELOCATION).correct()).isFalse();
	}

	@Test
	void comparesEnumsExactly() {
		Vacancy parsed = new Builder(LABEL).workFormat(WorkFormat.REMOTE).grade(Grade.LEAD).build();

		assertThat(score(parsed, Field.WORK_FORMAT).score()).isZero();
		assertThat(score(parsed, Field.GRADE).score()).isZero();
		assertThat(score(parsed, Field.WORK_FORMAT).expected()).isEqualTo("HYBRID");
		assertThat(score(parsed, Field.WORK_FORMAT).actual()).isEqualTo("REMOTE");
	}

	@Test
	void comparesSalaryAmountsByValue() {
		Vacancy parsed = new Builder(LABEL).salary(salary("70000.00", "1.0E5", "EUR", SalaryPeriod.YEAR)).build();

		assertThat(score(parsed, Field.SALARY_MIN).correct()).isTrue();
		assertThat(score(parsed, Field.SALARY_MAX).correct()).isTrue();
	}

	@Test
	void scoresEachSalaryPartSeparately() {
		Vacancy parsed = new Builder(LABEL).salary(salary("70000", null, null, SalaryPeriod.MONTH)).build();

		assertThat(score(parsed, Field.SALARY_MIN).correct()).isTrue();
		assertThat(score(parsed, Field.SALARY_MAX).correct()).isFalse();
		assertThat(score(parsed, Field.SALARY_CURRENCY).correct()).isFalse();
		assertThat(score(parsed, Field.SALARY_PERIOD).correct()).isFalse();
	}

	@Test
	void missingSalaryCountsAsAllPartsNotStated() {
		Vacancy noSalary = new Builder(LABEL).salary(null).build();
		Vacancy emptySalary = new Builder(LABEL).salary(salary(null, null, null, null)).build();

		assertThat(FieldComparator.compare(noSalary, emptySalary).overall()).isEqualTo(1);
		assertThat(List.of(Field.SALARY_MIN, Field.SALARY_MAX, Field.SALARY_CURRENCY, Field.SALARY_PERIOD))
			.allSatisfy(field -> assertThat(score(noSalary, field).score()).isZero());
	}

	@Test
	void scoresSkillListsWithPrecisionRecallAndF1() {
		Vacancy parsed = new Builder(LABEL).requiredSkills(List.of("Python", "RAG", "Docker")).build();

		FieldScore score = score(parsed, Field.REQUIRED_SKILLS);
		SetScore set = score.set();

		assertThat(set).isNotNull();
		assertThat(set.precision()).isCloseTo(2.0 / 3, within(1e-9));
		assertThat(set.recall()).isCloseTo(2.0 / 4, within(1e-9));
		assertThat(set.f1()).isCloseTo(4.0 / 7, within(1e-9));
		assertThat(score.score()).isEqualTo(set.f1());
		assertThat(set.missing()).containsExactly("nodejs", "kubernetes");
		assertThat(set.extra()).containsExactly("docker");
	}

	@Test
	void matchesSkillNamesIgnoringCaseSpacingAndPunctuationButKeepsPlusAndHash() {
		assertThat(FieldComparator.normalizeName("Node.js")).isEqualTo(FieldComparator.normalizeName("NodeJS"))
			.isEqualTo(FieldComparator.normalizeName(" node js "));
		assertThat(FieldComparator.normalizeName("CI/CD")).isEqualTo(FieldComparator.normalizeName("ci-cd"));
		assertThat(List.of("C", "C++", "C#")).extracting(FieldComparator::normalizeName).doesNotHaveDuplicates();
	}

	@Test
	void countsSkillsThatNormaliseToTheSameNameOnce() {
		Vacancy parsed = new Builder(LABEL).niceToHaveSkills(List.of("c++", "C++", "LoRA", "lora")).build();

		assertThat(score(parsed, Field.NICE_TO_HAVE_SKILLS).correct()).isTrue();
	}

	@Test
	void scoresEmptyListsWithoutDividingByZero() {
		Vacancy emptyLabel = new Builder(LABEL).niceToHaveSkills(List.of()).build();
		Vacancy emptyParse = new Builder(LABEL).niceToHaveSkills(List.of()).build();

		SetScore bothEmpty = score(emptyLabel, emptyParse, Field.NICE_TO_HAVE_SKILLS).set();
		SetScore extraOnly = score(emptyLabel, LABEL, Field.NICE_TO_HAVE_SKILLS).set();
		SetScore nothingParsed = score(LABEL, emptyParse, Field.NICE_TO_HAVE_SKILLS).set();

		assertThat(bothEmpty).extracting(SetScore::precision, SetScore::recall, SetScore::f1).containsExactly(1.0, 1.0,
				1.0);
		assertThat(extraOnly).extracting(SetScore::precision, SetScore::recall, SetScore::f1).containsExactly(0.0, 1.0,
				0.0);
		assertThat(nothingParsed).extracting(SetScore::precision, SetScore::recall, SetScore::f1).containsExactly(1.0,
				0.0, 0.0);
	}

	@Test
	void treatsMissingListAsEmpty() {
		Vacancy parsed = new Builder(LABEL).niceToHaveSkills(null).build();

		assertThat(score(parsed, Field.NICE_TO_HAVE_SKILLS).set()).extracting(SetScore::recall).isEqualTo(0.0);
		assertThat(score(parsed, Field.NICE_TO_HAVE_SKILLS).actual()).isEqualTo("null");
	}

	@Test
	void comparesLanguagesByNameOnly() {
		Vacancy otherLevel = new Builder(LABEL).languages(List.of(new LanguageRequirement("english", "C1"))).build();
		Vacancy extraLanguage = new Builder(LABEL).languages(
				List.of(new LanguageRequirement("English", "fluent"), new LanguageRequirement("Spanish", null)))
			.build();

		assertThat(score(otherLevel, Field.LANGUAGES).correct()).isTrue();
		assertThat(score(extraLanguage, Field.LANGUAGES).set()).extracting(SetScore::precision, SetScore::recall)
			.containsExactly(0.5, 1.0);
	}

	@Test
	void overallIsTheMeanOfAllFieldScores() {
		Vacancy parsed = new Builder(LABEL).grade(Grade.LEAD).requiredSkills(List.of("Python", "RAG")).build();

		double expected = (11 + 0 + 2.0 / 3) / Field.values().length;
		assertThat(FieldComparator.compare(LABEL, parsed).overall()).isCloseTo(expected, within(1e-9));
	}

	private static FieldScore score(Vacancy parsed, Field field) {
		return score(LABEL, parsed, field);
	}

	private static FieldScore score(Vacancy label, Vacancy parsed, Field field) {
		return FieldComparator.compare(label, parsed).score(field);
	}

	private static Salary salary(@Nullable String min, @Nullable String max, @Nullable String currency,
			@Nullable SalaryPeriod period) {
		return new Salary(min == null ? null : new BigDecimal(min), max == null ? null : new BigDecimal(max), currency,
				period);
	}

	/** Copies a {@link Vacancy} with some fields changed. */
	private static final class Builder {

		private String title;

		private String company;

		private @Nullable String location;

		private WorkFormat workFormat;

		private @Nullable Grade grade;

		private @Nullable Salary salary;

		private List<String> requiredSkills;

		private List<String> niceToHaveSkills;

		private List<LanguageRequirement> languages;

		private @Nullable Boolean relocation;

		Builder(Vacancy vacancy) {
			title = vacancy.title();
			company = vacancy.company();
			location = vacancy.location();
			workFormat = vacancy.workFormat();
			grade = vacancy.grade();
			salary = vacancy.salary();
			requiredSkills = vacancy.requiredSkills();
			niceToHaveSkills = vacancy.niceToHaveSkills();
			languages = vacancy.languages();
			relocation = vacancy.relocation();
		}

		Builder title(String value) {
			title = value;
			return this;
		}

		Builder location(@Nullable String value) {
			location = value;
			return this;
		}

		Builder workFormat(WorkFormat value) {
			workFormat = value;
			return this;
		}

		Builder grade(@Nullable Grade value) {
			grade = value;
			return this;
		}

		Builder salary(@Nullable Salary value) {
			salary = value;
			return this;
		}

		Builder requiredSkills(List<String> value) {
			requiredSkills = value;
			return this;
		}

		Builder niceToHaveSkills(@Nullable List<String> value) {
			niceToHaveSkills = value;
			return this;
		}

		Builder languages(List<LanguageRequirement> value) {
			languages = value;
			return this;
		}

		Builder relocation(@Nullable Boolean value) {
			relocation = value;
			return this;
		}

		Vacancy build() {
			return new Vacancy(title, company, location, workFormat, grade, salary, requiredSkills, niceToHaveSkills,
					languages, relocation);
		}
	}
}
