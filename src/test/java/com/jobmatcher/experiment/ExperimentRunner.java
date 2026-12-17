package com.jobmatcher.experiment;

import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.eval.RecordedAnswers.RecordingChatModel;
import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.prompt.Prompts;
import com.jobmatcher.vacancy.Attempt;
import com.jobmatcher.vacancy.ParseReport;
import com.jobmatcher.vacancy.VacancyParser;
import jakarta.validation.Validator;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Parses every vacancy with every variant, run after run, and keeps a {@link ParseRecord} of each parse. The runs go
 * through all variants in turn, so a slow or failing period of the API affects every variant alike.
 * <p>
 * A parse that fails at the provider is recorded and retried once after the last run, when a busy spell of the API
 * may have passed. The Anthropic client has already retried it by then: twice by default on 408, 409, 429 and 5xx
 * ({@code spring.ai.anthropic.max-retries}). Any other exception stops the experiment, since it points to a broken
 * setup that would fail every parse alike: a request the API rejects (other 4xx, such as 400 for a schema it doesn't
 * accept or 401 for a wrong key) or a bug.
 */
public final class ExperimentRunner {

	/** Client errors the Anthropic client retries, since they depend on the moment rather than on the request. */
	private static final Set<Integer> TRANSIENT = Set.of(408, 409, 429);

	private final ChatModel chatModel;

	private final Prompts prompts;

	private final Validator validator;

	private final List<EvalCase> cases;

	private final PrintStream progress;

	private final Consumer<ParseRecord> saved;

	private final ExampleBorrowings borrowings = ExampleBorrowings.fromFewShotExamples();

	/**
	 * Uses the real parser with each variant's mode and system prompt over {@code chatModel}.
	 *
	 * @param cases the vacancies to parse, in order
	 * @param progress where to print one line per parse, so a long run shows that it is moving
	 * @param saved receives each record as soon as its parse is done, the retries too, e.g. to append it to a file
	 */
	public ExperimentRunner(ChatModel chatModel, Prompts prompts, Validator validator, List<EvalCase> cases,
			PrintStream progress, Consumer<ParseRecord> saved) {
		this.chatModel = chatModel;
		this.prompts = prompts;
		this.validator = validator;
		this.cases = List.copyOf(cases);
		this.progress = progress;
		this.saved = saved;
	}

	/** Returns the records in run, variant and vacancy order, with the retried parses in place of their failures. */
	public List<ParseRecord> run(List<Variant> variants, int runs) {
		List<ParseRecord> records = new ArrayList<>();
		for (int run = 1; run <= runs; run++) {
			for (Variant variant : variants) {
				for (EvalCase evalCase : cases) {
					ParseRecord record = parse(variant, run, evalCase);
					records.add(record);
					saved.accept(record);
					report("run " + run + "/" + runs, record);
				}
			}
		}
		for (int index = 0; index < records.size(); index++) {
			ParseRecord failed = records.get(index);
			if (failed.apiError() != null) {
				Variant variant = variants.stream().filter(v -> v.name().equals(failed.variant())).findFirst()
					.orElseThrow();
				EvalCase evalCase = cases.stream().filter(c -> c.name().equals(failed.vacancy())).findFirst()
					.orElseThrow();
				ParseRecord retried = parse(variant, failed.run(), evalCase);
				records.set(index, retried);
				saved.accept(retried);
				report("retry of run " + failed.run(), retried);
			}
		}
		return records;
	}

	private ParseRecord parse(Variant variant, int run, EvalCase evalCase) {
		RecordingChatModel model = new RecordingChatModel(chatModel);
		VacancyParser parser = new VacancyParser(ChatClient.builder(model), prompts, validator, variant.mode(),
				variant.systemPrompt());
		long start = System.nanoTime();
		try {
			ParseReport report = parser.parseWithReport(evalCase.text());
			return ParseRecord.of(variant.name(), run, evalCase, report.attempts(), report.vacancy(), model.calls(),
					null, elapsedMs(start), borrowings);
		}
		catch (RuntimeException ex) {
			String apiError = apiError(ex);
			if (apiError == null) {
				throw ex;
			}
			return ParseRecord.of(variant.name(), run, evalCase, List.of(), null, model.calls(), apiError,
					elapsedMs(start), borrowings);
		}
	}

	/** Describes a provider failure, or returns {@code null} if the exception is none or the API rejected the request. */
	private static @Nullable String apiError(RuntimeException ex) {
		if (ex instanceof NoModelAnswerException) {
			return ex.getMessage();
		}
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause instanceof AnthropicServiceException service && rejected(service.statusCode())) {
				return null;
			}
			if (cause instanceof AnthropicException) {
				return cause.getClass().getSimpleName() + ": " + cause.getMessage();
			}
		}
		return null;
	}

	/** Whether the status says the request itself is wrong, so that sending it again can't help. */
	private static boolean rejected(int status) {
		return status >= 400 && status < 500 && !TRANSIENT.contains(status);
	}

	private void report(String label, ParseRecord record) {
		String outcome = record.apiError() != null ? "API ERROR: " + record.apiError() : outcome(record.attempts());
		progress.printf(Locale.ROOT, "%s · %s · %s · %s · %.1f s%n", label, record.variant(), record.vacancy(), outcome,
				record.latencyMs() / 1000.0);
	}

	private static long elapsedMs(long start) {
		return (System.nanoTime() - start) / 1_000_000;
	}

	/** The attempt results in order, e.g. {@code INVALID → VALID}. */
	private static String outcome(List<Attempt> attempts) {
		return attempts.stream().map(attempt -> attempt.result().name()).collect(Collectors.joining(" → "));
	}
}
