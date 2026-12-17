package com.jobmatcher.experiment;

import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.eval.FieldComparator;
import com.jobmatcher.eval.FieldComparator.VacancyComparison;
import com.jobmatcher.eval.RecordedAnswers.Call;
import com.jobmatcher.vacancy.Attempt;
import com.jobmatcher.vacancy.Vacancy;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Everything about one parse of one vacancy in one run of one variant.
 *
 * @param variant the variant name
 * @param run the run number, from 1
 * @param vacancy the vacancy's file name without extension, e.g. {@code 07-logicalis}
 * @param attempts how each attempt turned out; empty after an API error
 * @param parsed the valid vacancy, or {@code null} if the corrected answer still had errors or the API failed
 * @param answers the model's answer texts, in call order
 * @param fenced whether the first answer is wrapped in a Markdown code block, which the parser strips; counted for
 *     experiment 1, since a model asked for JSON in the prompt is likelier to fence it
 * @param apiError what went wrong with the provider, or {@code null} if it answered
 * @param latencyMs the time the model calls took, all attempts together; after an API error, the time the whole
 *     parse took, since the failed call has no answer to time
 * @param inputTokens the prompt tokens of all attempts together
 * @param outputTokens the completion tokens of all attempts together
 * @param comparison the field scores of {@code parsed} against the label, or {@code null} without a parsed vacancy
 * @param salary the salary parts {@code parsed} fills in although the label leaves them out
 * @param borrowed the skills and languages {@code parsed} took from the few-shot examples, see
 *     {@link ExampleBorrowings}
 */
public record ParseRecord(String variant, int run, String vacancy, List<Attempt> attempts, @Nullable Vacancy parsed,
		List<String> answers, boolean fenced, @Nullable String apiError, long latencyMs, int inputTokens,
		int outputTokens, @Nullable VacancyComparison comparison, SalaryHallucinations salary,
		List<String> borrowed) {

	private static final String FENCE = "```";

	public ParseRecord {
		attempts = List.copyOf(attempts);
		answers = List.copyOf(answers);
		borrowed = List.copyOf(borrowed);
	}

	/**
	 * Builds the record of a parse and derives the rest from it.
	 *
	 * @param evalCase the vacancy that was parsed, with its label
	 * @param calls the model's answers, in call order
	 * @param parseMs the time the whole parse took, used only after an API error
	 * @param borrowings the names of the few-shot examples
	 */
	public static ParseRecord of(String variant, int run, EvalCase evalCase, List<Attempt> attempts,
			@Nullable Vacancy parsed, List<Call> calls, @Nullable String apiError, long parseMs,
			ExampleBorrowings borrowings) {
		List<String> answers = calls.stream().map(Call::text).toList();
		boolean fenced = !answers.isEmpty() && answers.getFirst().stripLeading().startsWith(FENCE);
		long latencyMs = apiError != null ? parseMs : calls.stream().mapToLong(Call::durationMs).sum();
		int inputTokens = calls.stream().mapToInt(Call::inputTokens).sum();
		int outputTokens = calls.stream().mapToInt(Call::outputTokens).sum();
		VacancyComparison comparison = parsed == null ? null : FieldComparator.compare(evalCase.expected(), parsed);
		return new ParseRecord(variant, run, evalCase.name(), attempts, parsed, answers, fenced, apiError, latencyMs,
				inputTokens, outputTokens, comparison,
				SalaryHallucinations.of(evalCase.expected(), parsed, evalCase.text()),
				borrowings.in(evalCase.expected(), parsed, evalCase.text()));
	}
}
