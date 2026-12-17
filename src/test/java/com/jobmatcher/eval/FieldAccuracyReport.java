package com.jobmatcher.eval;

import com.jobmatcher.eval.FieldComparator.Field;
import com.jobmatcher.eval.FieldComparator.FieldScore;
import com.jobmatcher.eval.FieldComparator.SetScore;
import com.jobmatcher.eval.FieldComparator.VacancyComparison;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

/**
 * Field-level accuracy over the eval dataset: the mean score of each {@link Field} across all vacancies, and their
 * mean as the overall accuracy. A vacancy whose parse failed scores 0 on every field. The report renders as Markdown,
 * for the console and for {@code target/eval-report.md}.
 */
public final class FieldAccuracyReport {

	private final Map<String, VacancyComparison> comparisons = new LinkedHashMap<>();

	private final Map<String, String> failures = new LinkedHashMap<>();

	/** Adds the comparison of one vacancy, named after its file without the extension, e.g. {@code 02-space-inch}. */
	public FieldAccuracyReport add(String vacancy, VacancyComparison comparison) {
		comparisons.put(vacancy, comparison);
		return this;
	}

	/** Adds a vacancy whose parse failed, e.g. with a {@code VacancyParsingException}. */
	public FieldAccuracyReport addFailure(String vacancy, String reason) {
		failures.put(vacancy, reason);
		return this;
	}

	public int vacancies() {
		return comparisons.size() + failures.size();
	}

	/** Mean score of the field across all vacancies, failed ones included as 0. */
	public double accuracy(Field field) {
		if (vacancies() == 0) {
			return 0;
		}
		return comparisons.values().stream().mapToDouble(comparison -> comparison.score(field).score()).sum()
				/ vacancies();
	}

	/** Mean of the field accuracies, so every field weighs the same. */
	public double overall() {
		return List.of(Field.values()).stream().mapToDouble(this::accuracy).average().orElse(0);
	}

	public String toMarkdown() {
		StringBuilder out = new StringBuilder();
		out.append("# Field-level accuracy\n\n");
		out.append("Vacancies: ").append(vacancies());
		if (!failures.isEmpty()) {
			out.append(" (").append(failures.size()).append(" failed to parse, scored 0)");
		}
		out.append("  \nOverall accuracy: **").append(percent(overall())).append("**\n\n");
		appendFieldTable(out);
		appendVacancyTable(out);
		appendDifferences(out);
		return out.toString();
	}

	/** Writes {@link #toMarkdown()} to the file, creating its folder if needed. */
	public void writeTo(Path file) {
		try {
			Path folder = file.toAbsolutePath().getParent();
			if (folder != null) {
				Files.createDirectories(folder);
			}
			Files.writeString(file, toMarkdown(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not write the eval report to " + file, ex);
		}
	}

	private void appendFieldTable(StringBuilder out) {
		out.append("## By field\n\n");
		out.append("Lists score their F1. Precision and recall are means over the vacancies that parsed.\n\n");
		out.append("| Field | Accuracy | Correct | Precision | Recall |\n");
		out.append("|---|---:|---:|---:|---:|\n");
		for (Field field : Field.values()) {
			List<FieldScore> scores = comparisons.values().stream().map(comparison -> comparison.score(field)).toList();
			long correct = scores.stream().filter(FieldScore::correct).count();
			List<SetScore> sets = scores.stream().map(FieldScore::set).filter(Objects::nonNull).toList();
			out.append("| ").append(fieldName(field))
				.append(" | ").append(percent(accuracy(field)))
				.append(" | ").append(correct).append('/').append(vacancies())
				.append(" | ").append(sets.isEmpty() ? "" : percent(mean(sets, SetScore::precision)))
				.append(" | ").append(sets.isEmpty() ? "" : percent(mean(sets, SetScore::recall)))
				.append(" |\n");
		}
		out.append('\n');
	}

	private void appendVacancyTable(StringBuilder out) {
		out.append("## By vacancy\n\n");
		out.append("| Vacancy | Accuracy | Fields not fully correct |\n");
		out.append("|---|---:|---|\n");
		comparisons.forEach((vacancy, comparison) -> out.append("| ").append(vacancy)
			.append(" | ").append(percent(comparison.overall()))
			.append(" | ").append(comparison.scores().stream().filter(score -> !score.correct())
				.map(score -> fieldName(score.field()))
				.collect(Collectors.joining(", ")))
			.append(" |\n"));
		failures.forEach((vacancy, reason) -> out.append("| ").append(vacancy).append(" | ").append(percent(0))
			.append(" | parse failed: ").append(cell(reason)).append(" |\n"));
		out.append('\n');
	}

	private void appendDifferences(StringBuilder out) {
		out.append("## Differences\n\n");
		boolean any = false;
		for (Map.Entry<String, VacancyComparison> entry : comparisons.entrySet()) {
			List<String> lines = new ArrayList<>();
			for (FieldScore score : entry.getValue().scores()) {
				if (score.correct()) {
					continue;
				}
				SetScore set = score.set();
				if (set == null) {
					lines.add("- " + fieldName(score.field()) + ": expected `" + score.expected() + "`, got `"
							+ score.actual() + "`");
				}
				else {
					lines.add("- " + fieldName(score.field()) + " (F1 " + percent(score.score()) + "): missing "
							+ set.missing() + ", extra " + set.extra());
				}
			}
			if (!lines.isEmpty()) {
				any = true;
				out.append("### ").append(entry.getKey()).append("\n\n").append(String.join("\n", lines)).append("\n\n");
			}
		}
		if (!any) {
			out.append("None.\n");
		}
	}

	private static double mean(List<SetScore> sets, ToDoubleFunction<SetScore> value) {
		return sets.stream().mapToDouble(value).average().orElse(0);
	}

	/** The field's name as in {@code Vacancy}, e.g. {@code salaryMin}. */
	public static String fieldName(Field field) {
		String[] words = field.name().toLowerCase(Locale.ROOT).split("_");
		StringBuilder name = new StringBuilder(words[0]);
		for (int i = 1; i < words.length; i++) {
			name.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
		}
		return name.toString();
	}

	/** A share as a percentage with one decimal, e.g. {@code 89.0%}. */
	public static String percent(double value) {
		return String.format(Locale.ROOT, "%.1f%%", value * 100);
	}

	private static String cell(String text) {
		return text.replace("|", "\\|").replace("\n", " ");
	}
}
