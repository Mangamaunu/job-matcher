package com.jobmatcher.eval;

import com.jobmatcher.vacancy.LanguageRequirement;
import com.jobmatcher.vacancy.Salary;
import com.jobmatcher.vacancy.Vacancy;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Compares a parsed {@link Vacancy} with its label field by field. Each field gets a score from 0 to 1:
 * <ul>
 * <li>enums, {@code relocation} and the salary parts: 1 for an exact match, otherwise 0; {@code null} matches
 * {@code null}, and a missing salary counts as a salary whose parts are all {@code null};</li>
 * <li>{@code title} and {@code company}: 1 if the strings are equal after {@link #normalizeText normalisation};</li>
 * <li>{@code location}: as {@code title}, and also 1 if the first part before a comma, usually the city, is equal, so
 * "Barcelona" matches "Barcelona, Spain";</li>
 * <li>skill lists and languages: the F1 score of the two sets of {@link #normalizeName normalised} names. Languages are
 * compared by name only, not by level.</li>
 * </ul>
 */
public final class FieldComparator {

	private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^\\p{L}\\p{N}]+");

	private static final Pattern NOT_PART_OF_NAME = Pattern.compile("[^\\p{L}\\p{N}+#]+");

	private FieldComparator() {
	}

	public static VacancyComparison compare(Vacancy expected, Vacancy actual) {
		Salary expectedSalary = salaryOrEmpty(expected.salary());
		Salary actualSalary = salaryOrEmpty(actual.salary());
		return new VacancyComparison(List.of(
				text(Field.TITLE, expected.title(), actual.title()),
				text(Field.COMPANY, expected.company(), actual.company()),
				location(expected.location(), actual.location()),
				exact(Field.WORK_FORMAT, expected.workFormat(), actual.workFormat()),
				exact(Field.GRADE, expected.grade(), actual.grade()),
				amount(Field.SALARY_MIN, expectedSalary.min(), actualSalary.min()),
				amount(Field.SALARY_MAX, expectedSalary.max(), actualSalary.max()),
				exact(Field.SALARY_CURRENCY, expectedSalary.currency(), actualSalary.currency()),
				exact(Field.SALARY_PERIOD, expectedSalary.period(), actualSalary.period()),
				names(Field.REQUIRED_SKILLS, expected.requiredSkills(), actual.requiredSkills(), Function.identity()),
				names(Field.NICE_TO_HAVE_SKILLS, expected.niceToHaveSkills(), actual.niceToHaveSkills(),
						Function.identity()),
				names(Field.LANGUAGES, expected.languages(), actual.languages(), LanguageRequirement::language),
				exact(Field.RELOCATION, expected.relocation(), actual.relocation())));
	}

	/**
	 * Unicode compatibility forms, lower case, every run of characters other than letters and digits replaced by one
	 * space: "Senior AI Engineer (B2B)" and "senior ai engineer b2b" are equal.
	 */
	static String normalizeText(String value) {
		String result = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
		return NON_ALPHANUMERIC.matcher(result).replaceAll(" ").strip();
	}

	/**
	 * As {@link #normalizeText}, but every character other than letters, digits, {@code +} and {@code #} is removed:
	 * "Node.js", "NodeJS" and "node js" are equal, while "C++" and "C#" stay apart from "C".
	 */
	public static String normalizeName(String value) {
		String result = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
		return NOT_PART_OF_NAME.matcher(result).replaceAll("");
	}

	private static FieldScore exact(Field field, @Nullable Object expected, @Nullable Object actual) {
		return FieldScore.of(field, Objects.equals(expected, actual), display(expected), display(actual));
	}

	private static FieldScore amount(Field field, @Nullable BigDecimal expected, @Nullable BigDecimal actual) {
		boolean equal = expected == null ? actual == null : actual != null && expected.compareTo(actual) == 0;
		return FieldScore.of(field, equal, display(expected), display(actual));
	}

	private static FieldScore text(Field field, @Nullable String expected, @Nullable String actual) {
		boolean equal = expected == null ? actual == null
				: actual != null && normalizeText(expected).equals(normalizeText(actual));
		return FieldScore.of(field, equal, display(expected), display(actual));
	}

	private static FieldScore location(@Nullable String expected, @Nullable String actual) {
		boolean equal = expected == null ? actual == null
				: actual != null && (normalizeText(expected).equals(normalizeText(actual))
						|| normalizeText(firstPart(expected)).equals(normalizeText(firstPart(actual))));
		return FieldScore.of(Field.LOCATION, equal, display(expected), display(actual));
	}

	private static <T> FieldScore names(Field field, @Nullable List<T> expected, @Nullable List<T> actual,
			Function<T, String> name) {
		SetScore set = SetScore.of(normalizedNames(expected, name), normalizedNames(actual, name));
		return new FieldScore(field, set.f1(), display(expected, name), display(actual, name), set);
	}

	private static <T> Set<String> normalizedNames(@Nullable Collection<T> items, Function<T, String> name) {
		Set<String> names = new LinkedHashSet<>();
		if (items != null) {
			items.stream().filter(Objects::nonNull).map(name).filter(Objects::nonNull).map(FieldComparator::normalizeName)
				.filter(normalized -> !normalized.isEmpty())
				.forEach(names::add);
		}
		return names;
	}

	private static String firstPart(String location) {
		int comma = location.indexOf(',');
		return comma < 0 ? location : location.substring(0, comma);
	}

	private static Salary salaryOrEmpty(@Nullable Salary salary) {
		return salary != null ? salary : new Salary(null, null, null, null);
	}

	private static String display(@Nullable Object value) {
		return value == null ? "null" : value instanceof BigDecimal amount ? amount.toPlainString() : value.toString();
	}

	private static <T> String display(@Nullable List<T> items, Function<T, String> name) {
		if (items == null) {
			return "null";
		}
		List<String> names = new ArrayList<>();
		items.stream().filter(Objects::nonNull).map(name).forEach(names::add);
		return names.toString();
	}

	/** The fields of a {@link Vacancy} that are scored, with the salary split into its parts. */
	public enum Field {

		TITLE, COMPANY, LOCATION, WORK_FORMAT, GRADE, SALARY_MIN, SALARY_MAX, SALARY_CURRENCY, SALARY_PERIOD,
		REQUIRED_SKILLS, NICE_TO_HAVE_SKILLS, LANGUAGES, RELOCATION
	}

	/**
	 * The score of one field.
	 *
	 * @param field the field
	 * @param score from 0 to 1: 0 or 1 for single values, the F1 score for lists
	 * @param expected the labelled value, for display
	 * @param actual the parsed value, for display
	 * @param set precision, recall and the differing names for lists; {@code null} for single values
	 */
	public record FieldScore(Field field, double score, String expected, String actual, @Nullable SetScore set) {

		static FieldScore of(Field field, boolean correct, String expected, String actual) {
			return new FieldScore(field, correct ? 1 : 0, expected, actual, null);
		}

		public boolean correct() {
			return score == 1;
		}
	}

	/**
	 * Precision, recall and F1 of a parsed list against its label, on normalised names. An empty list has nothing
	 * wrong in it: its precision is 1, and an empty label is fully recalled. Two empty lists score 1.
	 *
	 * @param precision share of the parsed names that are in the label
	 * @param recall share of the labelled names that were parsed
	 * @param f1 harmonic mean of precision and recall; 0 when either is 0
	 * @param missing labelled names that weren't parsed
	 * @param extra parsed names that aren't in the label
	 */
	public record SetScore(double precision, double recall, double f1, Set<String> missing, Set<String> extra) {

		static SetScore of(Set<String> expected, Set<String> actual) {
			Set<String> matched = new LinkedHashSet<>(expected);
			matched.retainAll(actual);
			Set<String> missing = new LinkedHashSet<>(expected);
			missing.removeAll(actual);
			Set<String> extra = new LinkedHashSet<>(actual);
			extra.removeAll(expected);
			double precision = actual.isEmpty() ? 1 : (double) matched.size() / actual.size();
			double recall = expected.isEmpty() ? 1 : (double) matched.size() / expected.size();
			double f1 = precision + recall == 0 ? 0 : 2 * precision * recall / (precision + recall);
			return new SetScore(precision, recall, f1, missing, extra);
		}
	}

	/**
	 * The scores of all {@link Field}s for one vacancy, in the order of the enum.
	 *
	 * @param scores one score per field
	 */
	public record VacancyComparison(List<FieldScore> scores) {

		public FieldScore score(Field field) {
			return scores.stream().filter(score -> score.field() == field).findFirst().orElseThrow();
		}

		/** Mean of all field scores. */
		public double overall() {
			return scores.stream().mapToDouble(FieldScore::score).average().orElse(0);
		}
	}
}
