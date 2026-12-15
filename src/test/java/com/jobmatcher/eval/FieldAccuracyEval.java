package com.jobmatcher.eval;

import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.VacancyParsingException;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

/** Runs a parser over the eval dataset and scores every result against its label. */
public final class FieldAccuracyEval {

	/** Where both eval modes write their report. */
	public static final Path REPORT_FILE = Path.of("target/eval-report.md");

	/**
	 * The lowest overall accuracy both eval modes accept. Set after the first live run (claude-sonnet-5-5,
	 * 2026-12-15: 89.0%), a few points below it to allow for run-to-run variation of the live model.
	 */
	public static final double MIN_OVERALL_ACCURACY = 0.85;

	private FieldAccuracyEval() {
	}

	/**
	 * Parses each case with {@code parse} and compares the result with the label. A case that the parser rejects
	 * ({@link VacancyParsingException}, {@link NoModelAnswerException}) is a failure in the report; any other
	 * exception stops the eval, since it points to a broken setup rather than a wrong answer.
	 */
	public static FieldAccuracyReport run(List<EvalCase> cases, Function<EvalCase, Vacancy> parse) {
		FieldAccuracyReport report = new FieldAccuracyReport();
		for (EvalCase evalCase : cases) {
			try {
				report.add(evalCase.name(), FieldComparator.compare(evalCase.expected(), parse.apply(evalCase)));
			}
			catch (VacancyParsingException | NoModelAnswerException ex) {
				report.addFailure(evalCase.name(), ex.getMessage());
			}
		}
		return report;
	}

	/** Prints the report and writes it to {@link #REPORT_FILE}. */
	public static void publish(FieldAccuracyReport report) {
		report.writeTo(REPORT_FILE);
		System.out.println(report.toMarkdown());
		System.out.println("Report written to " + REPORT_FILE.toAbsolutePath());
	}
}
