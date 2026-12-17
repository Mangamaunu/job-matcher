package com.jobmatcher.experiment;

import com.anthropic.core.JsonValue;
import com.anthropic.core.http.Headers;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.UnexpectedStatusCodeException;
import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.testsupport.TestPrompts;
import com.jobmatcher.vacancy.AttemptResult;
import com.jobmatcher.vacancy.Attempt;
import com.jobmatcher.vacancy.StructuredOutputMode;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.WorkFormat;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.jobmatcher.testsupport.ChatResponses.mockChatModel;
import static com.jobmatcher.testsupport.ChatResponses.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class ExperimentRunnerTest {

	private static final String VALID = """
			{"title":"AI Engineer","company":"Acme","workFormat":"REMOTE",
			 "requiredSkills":["Python"],"niceToHaveSkills":[],"languages":[]}""";

	/** Valid JSON for a {@link Vacancy}, but the title is blank. */
	private static final String BLANK_TITLE = """
			{"title":"","company":"Acme","workFormat":"REMOTE",
			 "requiredSkills":["Python"],"niceToHaveSkills":[],"languages":[]}""";

	private static final Vacancy LABEL = new Vacancy("AI Engineer", "Acme", null, WorkFormat.REMOTE, null, null,
			List.of("Python"), List.of(), List.of(), null);

	private static final List<EvalCase> CASES = List.of(new EvalCase("01-alpha", "Vacancy text ALPHA", LABEL),
			new EvalCase("02-beta", "Vacancy text BETA", LABEL));

	private static final List<Variant> VARIANTS = List.of(new Variant("one", StructuredOutputMode.NATIVE, "SYSTEM ONE"),
			new Variant("two", StructuredOutputMode.PROMPT, "SYSTEM TWO"));

	private static ValidatorFactory validatorFactory;

	private final ByteArrayOutputStream progress = new ByteArrayOutputStream();

	/** Calls so far per variant and vacancy, keyed like {@code SYSTEM ONE|ALPHA}. */
	private final Map<String, Integer> calls = new HashMap<>();

	private final List<ParseRecord> saved = new ArrayList<>();

	private ChatModel model;

	private ExperimentRunner runner;

	@BeforeAll
	static void createValidatorFactory() {
		validatorFactory = Validation.buildDefaultValidatorFactory();
	}

	@AfterAll
	static void closeValidatorFactory() {
		validatorFactory.close();
	}

	@BeforeEach
	void createRunner() {
		model = mockChatModel();
		runner = new ExperimentRunner(model, TestPrompts.load(), validatorFactory.getValidator(), CASES,
				new PrintStream(progress, true, StandardCharsets.UTF_8), saved::add);
	}

	@Test
	void parsesEveryVacancyWithEveryVariantRunAfterRun() {
		answer((key, call) -> text(VALID));

		List<ParseRecord> records = runner.run(VARIANTS, 2);

		assertThat(records).extracting(ParseRecord::run, ParseRecord::variant, ParseRecord::vacancy)
			.containsExactly(tuple(1, "one", "01-alpha"), tuple(1, "one", "02-beta"), tuple(1, "two", "01-alpha"),
					tuple(1, "two", "02-beta"), tuple(2, "one", "01-alpha"), tuple(2, "one", "02-beta"),
					tuple(2, "two", "01-alpha"), tuple(2, "two", "02-beta"));
		assertThat(records).allSatisfy(record -> {
			assertThat(record.attempts()).containsExactly(new Attempt(1, AttemptResult.VALID, List.of()));
			assertThat(record.parsed()).isEqualTo(LABEL);
			assertThat(record.answers()).containsExactly(VALID);
			assertThat(record.apiError()).isNull();
			assertThat(record.fenced()).isFalse();
			assertThat(record.comparison()).isNotNull();
			assertThat(record.comparison().overall()).isOne();
		});
		assertThat(calls).containsOnlyKeys("SYSTEM ONE|ALPHA", "SYSTEM ONE|BETA", "SYSTEM TWO|ALPHA", "SYSTEM TWO|BETA")
			.allSatisfy((key, count) -> assertThat(count).isEqualTo(2));
		assertThat(saved).isEqualTo(records);
		assertThat(progressLines()).hasSize(8)
			.allMatch(line -> line.matches("run [12]/2 · (one|two) · 0[12]-(alpha|beta) · VALID · \\d+\\.\\d s"));
	}

	@Test
	void recordsBothAttemptsOfACorrectedAnswer() {
		answer((key, call) -> {
			pause(30);
			return key.endsWith("ALPHA") && call == 1 ? text(BLANK_TITLE, 1000, 200) : text(VALID, 1300, 150);
		});

		ParseRecord alpha = runner.run(VARIANTS.subList(0, 1), 1).getFirst();

		assertThat(alpha.attempts()).extracting(Attempt::result)
			.containsExactly(AttemptResult.INVALID, AttemptResult.VALID);
		assertThat(alpha.answers()).containsExactly(BLANK_TITLE, VALID);
		assertThat(alpha.inputTokens()).isEqualTo(2300);
		assertThat(alpha.outputTokens()).isEqualTo(350);
		assertThat(alpha.latencyMs()).isGreaterThanOrEqualTo(60);
		assertThat(progressLines().getFirst()).contains("· 01-alpha · INVALID → VALID ·");
	}

	@Test
	void retriesProviderFailureOnceAfterTheLastRun() {
		answer((key, call) -> key.equals("SYSTEM ONE|ALPHA") && call == 1 ? text("") : text(VALID));

		List<ParseRecord> records = runner.run(VARIANTS, 1);

		assertThat(records).hasSize(4);
		assertThat(records.getFirst()).satisfies(record -> {
			assertThat(record.vacancy()).isEqualTo("01-alpha");
			assertThat(record.apiError()).isNull();
			assertThat(record.parsed()).isEqualTo(LABEL);
		});
		assertThat(progressLines()).hasSize(5);
		assertThat(progressLines().getFirst()).startsWith("run 1/1 · one · 01-alpha · API ERROR: ");
		assertThat(progressLines().getLast()).startsWith("retry of run 1 · one · 01-alpha · VALID ·");
		assertThat(saved).hasSize(5);
		assertThat(saved.getFirst().apiError()).isNotNull();
		assertThat(saved.getLast()).isEqualTo(records.getFirst());
	}

	@Test
	void keepsTheErrorWhenTheRetryFailsToo() {
		answer((key, call) -> {
			if (key.endsWith("BETA")) {
				throw new IllegalStateException("call failed", new AnthropicIoException("connection reset"));
			}
			return text(VALID);
		});

		List<ParseRecord> records = runner.run(VARIANTS.subList(0, 1), 1);

		assertThat(records.getLast()).satisfies(record -> {
			assertThat(record.vacancy()).isEqualTo("02-beta");
			assertThat(record.apiError()).contains("AnthropicIoException").contains("connection reset");
			assertThat(record.attempts()).isEmpty();
			assertThat(record.parsed()).isNull();
		});
		assertThat(calls).containsEntry("SYSTEM ONE|BETA", 2);
	}

	@Test
	void recordsAParseThatFailsTwiceWithoutAVacancy() {
		answer((key, call) -> text(key.endsWith("ALPHA") ? BLANK_TITLE : VALID));

		List<ParseRecord> records = runner.run(VARIANTS.subList(0, 1), 1);

		assertThat(records).hasSize(2);
		assertThat(records.getFirst()).satisfies(record -> {
			assertThat(record.attempts()).extracting(Attempt::result)
				.containsExactly(AttemptResult.INVALID, AttemptResult.INVALID);
			assertThat(record.parsed()).isNull();
			assertThat(record.apiError()).isNull();
			assertThat(record.comparison()).isNull();
		});
		assertThat(calls).containsEntry("SYSTEM ONE|ALPHA", 2);
		assertThat(progressLines().getFirst()).contains("· 01-alpha · INVALID → INVALID ·");
	}

	@ParameterizedTest
	@ValueSource(ints = { 408, 409, 429, 500, 529 })
	void recordsTransientProviderErrors(int status) {
		answer((key, call) -> {
			if (key.endsWith("ALPHA")) {
				throw new IllegalStateException("call failed", providerError(status));
			}
			return text(VALID);
		});

		List<ParseRecord> records = runner.run(VARIANTS.subList(0, 1), 1);

		assertThat(records.getFirst().apiError()).startsWith("UnexpectedStatusCodeException");
		assertThat(records.getLast().parsed()).isEqualTo(LABEL);
	}

	@ParameterizedTest
	@ValueSource(ints = { 400, 401, 403, 404, 413 })
	void stopsWhenTheApiRejectsTheRequest(int status) {
		answer((key, call) -> {
			throw new IllegalStateException("call failed", providerError(status));
		});

		assertThatIllegalStateException().isThrownBy(() -> runner.run(VARIANTS, 1))
			.withCauseInstanceOf(UnexpectedStatusCodeException.class);
		assertThat(calls.values().stream().mapToInt(Integer::intValue).sum()).isOne();
	}

	@Test
	void stopsOnAnyOtherException() {
		answer((key, call) -> {
			throw new IllegalStateException("broken setup");
		});

		assertThatIllegalStateException().isThrownBy(() -> runner.run(VARIANTS, 1)).withMessage("broken setup");
		assertThat(calls.values().stream().mapToInt(Integer::intValue).sum()).isOne();
	}

	/**
	 * Runs the real {@code baseline} and {@code prompt} variants twice over two vacancies, writes every result file and
	 * reads them back, as {@code ParserExperimentsTest} does with the real model. Per variant and vacancy the model
	 * answers: baseline ALPHA valid; baseline BETA blank title, fixed on the second attempt; prompt ALPHA an API error
	 * in run 1, valid afterwards and on the retry; prompt BETA valid inside a Markdown code block.
	 */
	@Test
	void dryRunWritesEveryResultFile(@TempDir Path root) throws IOException {
		when(model.call(any(Prompt.class))).thenAnswer(invocation -> {
			Prompt prompt = invocation.getArgument(0);
			boolean promptMode = prompt.getUserMessages().stream()
				.anyMatch(message -> message.getText().contains("Your response should be in JSON format"));
			String key = (promptMode ? "prompt" : "baseline") + "|"
					+ (prompt.getUserMessages().getFirst().getText().contains("ALPHA") ? "ALPHA" : "BETA");
			int call = calls.merge(key, 1, Integer::sum);
			return switch (key) {
				case "baseline|ALPHA" -> text(VALID, 1000, 100);
				case "baseline|BETA" -> text(call % 2 == 1 ? BLANK_TITLE : VALID, 1000, 100);
				case "prompt|ALPHA" -> {
					if (call == 1) {
						throw new IllegalStateException("call failed", new AnthropicIoException("connection reset"));
					}
					yield text(VALID, 2000, 100);
				}
				default -> text("```json\n" + VALID + "\n```", 2000, 100);
			};
		});
		ExperimentResults results = ExperimentResults.create(root, LocalDateTime.of(2026, 12, 17, 10, 0));
		runner = new ExperimentRunner(model, TestPrompts.load(), validatorFactory.getValidator(), CASES,
				new PrintStream(progress, true, StandardCharsets.UTF_8), results::append);
		List<Variant> variants = List.of(Variant.named("baseline", TestPrompts.load()),
				Variant.named("prompt", TestPrompts.load()));

		List<ParseRecord> records = runner.run(variants, 2);
		results.writeFieldReports(records);
		results.writeSummary(ExperimentSummary.from(records, CASES));
		results.writeRunInfo(new RunInfo("claude-sonnet-5-5", LocalDateTime.of(2026, 12, 17, 10, 0),
				Duration.ofMinutes(1), "abc123", false, RunInfo.command(ExperimentSettings.parse("baseline,prompt", "2")),
				records));

		assertThat(records).extracting(ParseRecord::run, ParseRecord::variant, ParseRecord::vacancy)
			.containsExactly(tuple(1, "baseline", "01-alpha"), tuple(1, "baseline", "02-beta"),
					tuple(1, "prompt", "01-alpha"), tuple(1, "prompt", "02-beta"), tuple(2, "baseline", "01-alpha"),
					tuple(2, "baseline", "02-beta"), tuple(2, "prompt", "01-alpha"), tuple(2, "prompt", "02-beta"));
		assertThat(records).allSatisfy(record -> {
			assertThat(record.parsed()).isEqualTo(LABEL);
			assertThat(record.apiError()).isNull();
		});
		assertThat(records).filteredOn(record -> record.vacancy().equals("02-beta"))
			.extracting(ParseRecord::variant, record -> record.attempts().size(), ParseRecord::fenced)
			.containsExactly(tuple("baseline", 2, false), tuple("prompt", 1, true), tuple("baseline", 2, false),
					tuple("prompt", 1, true));
		assertThat(calls).containsExactlyInAnyOrderEntriesOf(
				Map.of("baseline|ALPHA", 2, "baseline|BETA", 4, "prompt|ALPHA", 3, "prompt|BETA", 2));

		Path folder = results.folder();
		assertThat(Files.readAllLines(folder.resolve(ExperimentResults.PARSES))).hasSize(9);
		assertThat(ExperimentResults.read(folder.resolve(ExperimentResults.PARSES))).isEqualTo(records);
		assertThat(folder).isDirectoryContaining("glob:**/baseline-run1.md")
			.isDirectoryContaining("glob:**/baseline-run2.md")
			.isDirectoryContaining("glob:**/prompt-run1.md")
			.isDirectoryContaining("glob:**/prompt-run2.md");
		assertThat(Files.readString(folder.resolve("summary.md")))
			.contains("| baseline | 0/4 (0 · 0) | 2/4 (1 · 1) | 2/4 (1 · 1) | 0/4 (0 · 0) | 0/4 (0 · 0) "
					+ "| 0/4 (0 · 0) | 100.0% (100.0%–100.0%) |")
			.contains("| prompt | 0/4 (0 · 0) | 0/4 (0 · 0) | 0/4 (0 · 0) | 0/4 (0 · 0) | 2/4 (1 · 1) "
					+ "| 0/4 (0 · 0) | 100.0% (100.0%–100.0%) |")
			.contains("- baseline: `title: must not be blank` × 2\n")
			.contains("- prompt: none\n")
			.doesNotContain("API errors left after the retry")
			.contains("| baseline | 0/4 (0 · 0) | 0/4 (0 · 0) |");
		assertThat(Files.readString(folder.resolve("run.md"))).contains("- Parses: 8")
			.contains("- Model answers: 10 (2 parses needed a second attempt)")
			.contains("- API errors left after the retry: 0");
		assertThat(progressLines()).hasSize(9)
			.anyMatch(line -> line.startsWith("run 1/2 · baseline · 02-beta · INVALID → VALID · "));
		assertThat(progressLines().get(2)).startsWith("run 1/2 · prompt · 01-alpha · API ERROR: AnthropicIoException");
		assertThat(progressLines().getLast()).startsWith("retry of run 1 · prompt · 01-alpha · VALID ·");
	}

	/** Answers each call by its variant's system prompt, its vacancy and how often that pair has been asked. */
	private void answer(Answers answers) {
		when(model.call(any(Prompt.class))).thenAnswer(invocation -> {
			Prompt prompt = invocation.getArgument(0);
			String user = prompt.getUserMessages().getFirst().getText();
			String key = prompt.getSystemMessage().getText() + "|" + (user.contains("ALPHA") ? "ALPHA" : "BETA");
			int call = calls.merge(key, 1, Integer::sum);
			return answers.answer(key, call);
		});
	}

	private static UnexpectedStatusCodeException providerError(int status) {
		return UnexpectedStatusCodeException.builder()
			.statusCode(status)
			.headers(Headers.builder().build())
			.body(JsonValue.from(Map.of("type", "error")))
			.build();
	}

	private static void pause(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private List<String> progressLines() {
		return progress.toString(StandardCharsets.UTF_8).lines().toList();
	}

	/** The model's answer to the {@code call}-th request for a variant and vacancy. */
	@FunctionalInterface
	private interface Answers {

		ChatResponse answer(String key, int call);
	}
}
