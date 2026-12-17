package com.jobmatcher.experiment;

import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.eval.FieldAccuracyReport;
import com.jobmatcher.eval.FieldComparator.Field;
import com.jobmatcher.experiment.SalaryHallucinations.Part;
import com.jobmatcher.vacancy.AttemptResult;
import com.jobmatcher.vacancy.Salary;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.DoubleSummaryStatistics;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

import static com.jobmatcher.eval.FieldAccuracyReport.fieldName;
import static com.jobmatcher.eval.FieldAccuracyReport.percent;

/**
 * The tables of {@code summary.md}: one section per experiment, each comparing {@code baseline} with the variant that
 * changes one thing. A count is written as {@code total/parses (run 1 · run 2 · ...)}; an accuracy as
 * {@code mean (min–max)} over the runs. A variant missing from the records is left out of the tables, and a section
 * with neither of its variants is left out.
 */
public final class ExperimentSummary {

	private static final String BASELINE = "baseline";

	private final List<ParseRecord> records;

	/** The names of the vacancies whose label has no salary. */
	private final Set<String> withoutSalary;

	private ExperimentSummary(List<ParseRecord> records, Set<String> withoutSalary) {
		this.records = List.copyOf(records);
		this.withoutSalary = withoutSalary;
	}

	/**
	 * @param records the parses, with retries in place of their failures
	 * @param cases the dataset the records were parsed from, for the labels
	 */
	public static ExperimentSummary from(List<ParseRecord> records, List<EvalCase> cases) {
		return new ExperimentSummary(records, cases.stream().filter(evalCase -> evalCase.expected().salary() == null)
			.map(EvalCase::name)
			.collect(Collectors.toSet()));
	}

	public String toMarkdown() {
		StringBuilder out = new StringBuilder("# Experiment summary\n\n");
		section(out, "prompt", "## 1. Native structured output vs JSON requested in the prompt\n\n",
				this::structuredOutput);
		section(out, "few-shot", "## 2. Zero-shot vs few-shot\n\n", this::fewShot);
		section(out, "no-rule", "## 3. Salary with and without the rule against inventing values\n\n",
				this::salaryRule);
		return out.toString();
	}

	private void section(StringBuilder out, String variant, String heading, SectionWriter writer) {
		List<String> variants = List.of(BASELINE, variant).stream().filter(this::ran).toList();
		if (!variants.isEmpty()) {
			out.append(heading);
			writer.write(out, variants);
		}
	}

	private void structuredOutput(StringBuilder out, List<String> variants) {
		out.append("Counted on the first attempt; the second attempt decides fixed or not fixed. Fenced: the first "
				+ "answer is wrapped in a Markdown code block.\n\n");
		out.append("| Variant | Unreadable | Invalid | Fixed | Not fixed | Fenced | API error |"
				+ " Accuracy | Mean time | Mean input tokens |\n");
		out.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
		for (String variant : variants) {
			out.append("| ").append(variant)
				.append(" | ").append(count(variant, record -> firstResult(record) == AttemptResult.UNREADABLE))
				.append(" | ").append(count(variant, record -> firstResult(record) == AttemptResult.INVALID))
				.append(" | ").append(count(variant, record -> secondResult(record) == AttemptResult.VALID))
				.append(" | ").append(count(variant,
						record -> secondResult(record) != null && secondResult(record) != AttemptResult.VALID))
				.append(" | ").append(count(variant, ParseRecord::fenced))
				.append(" | ").append(count(variant, record -> record.apiError() != null))
				.append(" | ").append(range(overallByRun(variant)))
				.append(" | ").append(format("%.1f s", mean(variant, record -> record.latencyMs() / 1000.0)))
				.append(" | ").append(format("%,.0f", mean(variant, ParseRecord::inputTokens)))
				.append(" |\n");
		}
		out.append("\n### Validation errors\n\nEvery error of every attempt, the most frequent first.\n\n");
		for (String variant : variants) {
			Map<String, Long> errors = new TreeMap<>(of(variant).stream().flatMap(record -> record.attempts().stream())
				.flatMap(attempt -> attempt.errors().stream())
				.collect(Collectors.groupingBy(error -> error, Collectors.counting())));
			out.append("- ").append(variant).append(": ").append(errors.isEmpty() ? "none"
					: errors.entrySet().stream()
						.sorted(Map.Entry.<String, Long>comparingByValue().reversed())
						.map(error -> "`" + error.getKey() + "` × " + error.getValue())
						.collect(Collectors.joining(", ")))
				.append('\n');
		}
		appendApiErrors(out, variants);
		out.append('\n');
	}

	private void fewShot(StringBuilder out, List<String> variants) {
		out.append("Accuracy per field as mean (min–max) over the runs; a failed parse scores 0.\n\n");
		out.append("| Field | ").append(String.join(" | ", variants)).append(" |\n");
		out.append("|---|").append("---:|".repeat(variants.size())).append('\n');
		for (Field field : Field.values()) {
			out.append("| ").append(fieldName(field));
			for (String variant : variants) {
				out.append(" | ").append(range(reportsByRun(variant).stream().map(report -> report.accuracy(field))
					.toList()));
			}
			out.append(" |\n");
		}
		out.append("| **Overall**");
		variants.forEach(variant -> out.append(" | **").append(range(overallByRun(variant))).append("**"));
		out.append(" |\n| Failed parses");
		variants.forEach(variant -> out.append(" | ").append(count(variant, record -> record.parsed() == null)));
		out.append(" |\n| Mean input tokens");
		variants.forEach(variant -> out.append(" | ").append(format("%,.0f", mean(variant, ParseRecord::inputTokens))));
		out.append(" |\n\n### Borrowed from the examples\n\n");
		out.append("Skills and languages from the few-shot examples that the parse lists although neither the "
				+ "vacancy's label nor its text has them.\n\n");
		for (String variant : variants) {
			Map<String, List<String>> borrowed = new TreeMap<>();
			of(variant).forEach(record -> record.borrowed().forEach(name -> borrowed
				.computeIfAbsent(name, key -> new ArrayList<>())
				.add(record.vacancy() + " run " + record.run())));
			out.append("- ").append(variant).append(": ").append(borrowed.isEmpty() ? "none"
					: borrowed.entrySet().stream()
						.map(name -> "`" + name.getKey() + "` × " + name.getValue().size() + " ("
								+ String.join(", ", name.getValue()) + ")")
						.collect(Collectors.joining("; ")))
				.append('\n');
		}
		out.append('\n');
	}

	private void salaryRule(StringBuilder out, List<String> variants) {
		out.append("Invented salary: the label has no salary but the parse has one, counted over the vacancies "
				+ "without a salary in their label (")
			.append(withoutSalary.size())
			.append(" in the dataset). Invented parts: over all vacancies, a part the label leaves "
					+ "out and the parse fills in. An invented amount found in the text is a misread number; one "
					+ "not found was made up.\n\n");
		out.append("| Variant | Invented salary | Min | Max | Currency | Period | Amounts in text | Amounts not in text |"
				+ " Accuracy |\n");
		out.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|\n");
		for (String variant : variants) {
			out.append("| ").append(variant)
				.append(" | ").append(count(variant, record -> withoutSalary.contains(record.vacancy()),
						record -> record.salary().inventedSalary()));
			for (Part part : Part.values()) {
				out.append(" | ").append(count(variant, record -> record.salary().inventedParts().contains(part)));
			}
			out.append(" | ").append(amounts(variant, true))
				.append(" | ").append(amounts(variant, false))
				.append(" | ").append(range(overallByRun(variant)))
				.append(" |\n");
		}
		out.append("\n### Every invented part\n\n");
		List<String> rows = new ArrayList<>();
		for (String variant : variants) {
			for (ParseRecord record : of(variant)) {
				for (Part part : record.salary().inventedParts()) {
					rows.add("| " + variant + " | " + record.vacancy() + " | " + record.run() + " | "
							+ part.name().toLowerCase(Locale.ROOT) + " | " + value(record, part) + " | "
							+ inText(record, part) + " |");
				}
			}
		}
		if (rows.isEmpty()) {
			out.append("None.\n\n");
		}
		else {
			out.append("| Variant | Vacancy | Run | Part | Value | In text |\n|---|---|---:|---|---|---|\n");
			rows.forEach(row -> out.append(row).append('\n'));
			out.append('\n');
		}
	}

	private void appendApiErrors(StringBuilder out, List<String> variants) {
		List<ParseRecord> failed = variants.stream().flatMap(variant -> of(variant).stream())
			.filter(record -> record.apiError() != null)
			.toList();
		if (!failed.isEmpty()) {
			out.append("\n### API errors left after the retry\n\n");
			failed.forEach(record -> out.append("- ").append(record.variant()).append(", ").append(record.vacancy())
				.append(" run ").append(record.run()).append(": ").append(record.apiError()).append('\n'));
		}
	}

	private String amounts(String variant, boolean inText) {
		long count = of(variant).stream().flatMap(record -> record.salary().inventedAmounts().stream())
			.filter(amount -> amount.inText() == inText)
			.count();
		return String.valueOf(count);
	}

	private static String value(ParseRecord record, Part part) {
		Salary salary = record.parsed() == null ? null : record.parsed().salary();
		Object value = salary == null ? null : switch (part) {
			case MIN -> salary.min();
			case MAX -> salary.max();
			case CURRENCY -> salary.currency();
			case PERIOD -> salary.period();
		};
		return value instanceof BigDecimal amount ? amount.toPlainString() : String.valueOf(value);
	}

	private static String inText(ParseRecord record, Part part) {
		return record.salary().inventedAmounts().stream().filter(amount -> amount.part() == part)
			.map(amount -> amount.inText() ? "yes" : "no")
			.findFirst()
			.orElse("");
	}

	private boolean ran(String variant) {
		return records.stream().anyMatch(record -> record.variant().equals(variant));
	}

	private List<ParseRecord> of(String variant) {
		return records.stream().filter(record -> record.variant().equals(variant)).toList();
	}

	private Set<Integer> runs(String variant) {
		return of(variant).stream().map(ParseRecord::run).collect(Collectors.toCollection(TreeSet::new));
	}

	private String count(String variant, Predicate<ParseRecord> counted) {
		return count(variant, record -> true, counted);
	}

	/**
	 * Formats how many of the variant's records that are {@code considered} are also {@code counted}, as
	 * {@code total/considered (run 1 · run 2 · ...)}.
	 */
	private String count(String variant, Predicate<ParseRecord> considered, Predicate<ParseRecord> counted) {
		List<ParseRecord> pool = of(variant).stream().filter(considered).toList();
		Map<Integer, Long> byRun = new LinkedHashMap<>();
		runs(variant).forEach(run -> byRun.put(run, 0L));
		pool.stream().filter(counted).forEach(record -> byRun.merge(record.run(), 1L, Long::sum));
		long total = byRun.values().stream().mapToLong(Long::longValue).sum();
		return total + "/" + pool.size() + " (" + byRun.values().stream().map(String::valueOf)
			.collect(Collectors.joining(" · ")) + ")";
	}

	private List<FieldAccuracyReport> reportsByRun(String variant) {
		return runs(variant).stream().map(run -> {
			FieldAccuracyReport report = new FieldAccuracyReport();
			of(variant).stream().filter(record -> record.run() == run).forEach(record -> {
				if (record.comparison() != null) {
					report.add(record.vacancy(), record.comparison());
				}
				else {
					report.addFailure(record.vacancy(), "failed");
				}
			});
			return report;
		}).toList();
	}

	private List<Double> overallByRun(String variant) {
		return reportsByRun(variant).stream().map(FieldAccuracyReport::overall).toList();
	}

	private double mean(String variant, ToDoubleFunction<ParseRecord> value) {
		return of(variant).stream().mapToDouble(value).average().orElse(0);
	}

	/** Formats the mean and, over more than one run, the range of the values. */
	private static String range(List<Double> values) {
		DoubleSummaryStatistics stats = values.stream().mapToDouble(Double::doubleValue).summaryStatistics();
		String mean = percent(stats.getAverage());
		return values.size() < 2 ? mean : mean + " (" + percent(stats.getMin()) + "–" + percent(stats.getMax()) + ")";
	}

	private static String format(String pattern, Object... values) {
		return String.format(Locale.ROOT, pattern, values);
	}

	private static @Nullable AttemptResult firstResult(ParseRecord record) {
		return record.attempts().isEmpty() ? null : record.attempts().getFirst().result();
	}

	private static @Nullable AttemptResult secondResult(ParseRecord record) {
		return record.attempts().size() < 2 ? null : record.attempts().get(1).result();
	}

	@FunctionalInterface
	private interface SectionWriter {

		void write(StringBuilder out, List<String> variants);
	}
}
