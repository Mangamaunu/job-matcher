package com.jobmatcher.experiment;

import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How an experiment run was made and what it cost, for {@code run.md}.
 *
 * @param model the model id the parser was configured with
 * @param start when the run started
 * @param duration how long the run took
 * @param commit the git commit the run was made on, or {@code null} if git couldn't tell
 * @param dirty whether tracked files had uncommitted changes, so that the commit doesn't describe the code exactly;
 *     untracked files, such as notes, don't count
 * @param command the command that starts the same run again
 * @param records the parses of the run, the retried ones in place of their failures
 */
public record RunInfo(String model, LocalDateTime start, Duration duration, @Nullable String commit, boolean dirty,
		String command, List<ParseRecord> records) {

	/**
	 * Dollars per million input and output tokens, from the Anthropic price list as of 2026-11-03. A model not listed
	 * here gets no cost in {@code run.md}.
	 */
	public static final Map<String, Price> PRICES = Map.of("claude-sonnet-5-5", new Price("2.00", "10.00"),
			"claude-opus-5-5", new Price("4.00", "20.00"));

	private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

	public RunInfo {
		records = List.copyOf(records);
	}

	/** The command of a run with these settings. */
	public static String command(ExperimentSettings settings) {
		return "./mvnw test -Dsurefire.excludedGroups= -Dgroups=experiment -Dexperiment.variants="
				+ String.join(",", settings.variants()) + " -Dexperiment.runs=" + settings.runs();
	}

	public String toMarkdown() {
		long answers = records.stream().mapToLong(record -> record.answers().size()).sum();
		long apiErrors = records.stream().filter(record -> record.apiError() != null).count();
		long corrected = records.stream().filter(record -> record.attempts().size() > 1).count();
		long inputTokens = records.stream().mapToLong(ParseRecord::inputTokens).sum();
		long outputTokens = records.stream().mapToLong(ParseRecord::outputTokens).sum();
		StringBuilder out = new StringBuilder();
		out.append("# Experiment run\n\n");
		row(out, "Model", model);
		row(out, "Started", start.toString());
		row(out, "Duration", format("%d min %d s", duration.toMinutes(), duration.toSecondsPart()));
		row(out, "Commit", commit == null ? "unknown" : commit + (dirty ? " with uncommitted changes" : ""));
		row(out, "Command", "`" + command + "`");
		row(out, "Parses", String.valueOf(records.size()));
		row(out, "Model answers", answers + " (" + corrected + " parses needed a second attempt)");
		row(out, "API errors left after the retry", String.valueOf(apiErrors));
		row(out, "Input tokens", format("%,d", inputTokens));
		row(out, "Output tokens", format("%,d", outputTokens));
		Price price = PRICES.get(model);
		row(out, "Cost", price == null ? "unknown: no price for " + model
				: "$" + price.cost(inputTokens, outputTokens) + " (input $" + price.input() + ", output $"
						+ price.output() + " per million tokens)");
		return out.toString();
	}

	private static void row(StringBuilder out, String name, String value) {
		out.append("- ").append(name).append(": ").append(value).append('\n');
	}

	/**
	 * A model's price.
	 *
	 * @param input dollars per million input tokens
	 * @param output dollars per million output tokens
	 */
	public record Price(String input, String output) {

		public BigDecimal cost(long inputTokens, long outputTokens) {
			return new BigDecimal(input).multiply(BigDecimal.valueOf(inputTokens))
				.add(new BigDecimal(output).multiply(BigDecimal.valueOf(outputTokens)))
				.divide(MILLION, 2, RoundingMode.HALF_UP);
		}
	}

	/** Formats with a dot as decimal separator and a comma between thousands, whatever the default locale. */
	private static String format(String pattern, Object... values) {
		return String.format(Locale.ROOT, pattern, values);
	}
}
