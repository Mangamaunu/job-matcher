package com.jobmatcher.experiment;

import com.jobmatcher.vacancy.Salary;
import com.jobmatcher.vacancy.Vacancy;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The salary a parse filled in although the label leaves it out, for the experiment that drops the rules against
 * inventing values from the system prompt.
 *
 * @param inventedSalary whether the label has no salary but the parse has one with at least one part filled in; a
 *     salary whose parts are all empty doesn't count
 * @param inventedParts the parts the label leaves empty and the parse fills in, over all vacancies, with or without
 *     a salary in the label; in the order of {@link Part}, so that a run is written the same way every time
 * @param inventedAmounts each invented amount and whether the vacancy text contains it, which tells a misread number
 *     (an investment, a team size) from one the model made up
 */
public record SalaryHallucinations(boolean inventedSalary, Set<Part> inventedParts,
		List<InventedAmount> inventedAmounts) {

	/** No invented salary, e.g. for a parse that failed. */
	public static final SalaryHallucinations NONE = new SalaryHallucinations(false, Set.of(), List.of());

	private static final Salary EMPTY = new Salary(null, null, null, null);

	private static final String SEPARATORS = ",.   ";

	public SalaryHallucinations {
		inventedParts = Collections.unmodifiableSet(
				inventedParts.isEmpty() ? EnumSet.noneOf(Part.class) : EnumSet.copyOf(inventedParts));
		inventedAmounts = List.copyOf(inventedAmounts);
	}

	/**
	 * Compares the parsed salary with the label and looks for each invented amount in the vacancy text.
	 *
	 * @param parsed the parsed vacancy, or {@code null} if the parse failed
	 * @param text the vacancy text the model read
	 */
	public static SalaryHallucinations of(Vacancy expected, @Nullable Vacancy parsed, String text) {
		if (parsed == null) {
			return NONE;
		}
		Salary label = expected.salary() == null ? EMPTY : expected.salary();
		Salary answer = parsed.salary() == null ? EMPTY : parsed.salary();
		Set<Part> parts = EnumSet.noneOf(Part.class);
		List<InventedAmount> amounts = new ArrayList<>();
		for (Part part : Part.values()) {
			if (part.of.apply(label) == null && part.of.apply(answer) != null) {
				parts.add(part);
				if (part.of.apply(answer) instanceof BigDecimal amount) {
					amounts.add(new InventedAmount(part, amount, inText(amount, text)));
				}
			}
		}
		boolean labelHasSalary = Part.stream().anyMatch(part -> part.of.apply(label) != null);
		boolean answerHasSalary = Part.stream().anyMatch(part -> part.of.apply(answer) != null);
		return new SalaryHallucinations(!labelHasSalary && answerHasSalary, parts, amounts);
	}

	/**
	 * Whether the text contains the amount: written plain, with a thousands separator ({@code 70,000},
	 * {@code 70.000}, {@code 70 000}), optionally followed by zero decimals ({@code 5.100.00}), or in thousands with k
	 * ({@code 70k}, {@code €70K}). A fractional amount is looked for with a point or a comma, also with two decimals
	 * ({@code 45.50} for 45.5). Case is ignored, and the amount must not be part of a larger number: {@code 70000} isn't
	 * found in {@code 170,000}, {@code 1,070,000} or {@code 70000.5}, and {@code 70} isn't found in {@code 70k}.
	 */
	static boolean inText(BigDecimal amount, String text) {
		String separator = "[" + SEPARATORS + "]";
		return spellings(amount).stream()
			.map(spelling -> Pattern.compile("(?<!\\d)(?<!\\d" + separator + ")" + Pattern.quote(spelling)
					+ (spelling.endsWith("k") ? "(?![\\p{L}\\d])"
							: "(?:[.,]00?)?(?!\\d)(?!" + separator + "\\d)(?!k(?!\\p{L}))"),
					Pattern.CASE_INSENSITIVE))
			.anyMatch(pattern -> pattern.matcher(text).find());
	}

	private static List<String> spellings(BigDecimal amount) {
		BigDecimal value = amount.stripTrailingZeros();
		if (value.scale() > 0) {
			List<String> spellings = new ArrayList<>();
			for (BigDecimal written : List.of(value, value.setScale(Math.max(2, value.scale())))) {
				spellings.add(written.toPlainString());
				spellings.add(written.toPlainString().replace('.', ','));
			}
			return spellings;
		}
		String digits = value.toPlainString();
		List<String> spellings = new ArrayList<>(List.of(digits));
		if (digits.length() > 3) {
			for (char separator : SEPARATORS.toCharArray()) {
				spellings.add(grouped(digits, separator));
			}
		}
		if (digits.length() > 3 && digits.endsWith("000")) {
			spellings.add(digits.substring(0, digits.length() - 3) + "k");
		}
		return spellings;
	}

	private static String grouped(String digits, char separator) {
		StringBuilder grouped = new StringBuilder(digits);
		for (int index = digits.length() - 3; index > 0; index -= 3) {
			grouped.insert(index, separator);
		}
		return grouped.toString();
	}

	/** A part of a salary. */
	public enum Part {

		MIN(Salary::min), MAX(Salary::max), CURRENCY(Salary::currency), PERIOD(Salary::period);

		private final Function<Salary, @Nullable Object> of;

		Part(Function<Salary, @Nullable Object> of) {
			this.of = of;
		}

		private static Stream<Part> stream() {
			return Arrays.stream(values());
		}
	}

	/**
	 * An amount the parse filled in although the label leaves it out.
	 *
	 * @param part {@link Part#MIN} or {@link Part#MAX}
	 * @param inText whether the vacancy text contains the amount, see {@link SalaryHallucinations#inText}
	 */
	public record InventedAmount(Part part, BigDecimal value, boolean inText) {
	}
}
