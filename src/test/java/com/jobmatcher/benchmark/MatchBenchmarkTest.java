package com.jobmatcher.benchmark;

import com.jobmatcher.eval.EvalDataset;
import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.experiment.RunInfo;
import com.jobmatcher.match.MatchService;
import com.jobmatcher.profile.CandidateProfileRepository;
import com.jobmatcher.prompt.Prompts;
import com.jobmatcher.vacancy.StructuredOutputMode;
import com.jobmatcher.vacancy.VacancyParser;
import jakarta.validation.Validator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Measures {@code /match} against the real model: wall-clock time, model calls and tokens per vacancy of the eval
 * dataset, one match each. Excluded from the normal build; run it with
 * <pre>{@code ./mvnw test -Dsurefire.excludedGroups= -Dgroups=benchmark -Dbenchmark.label=after}</pre>
 * It writes one JSON line per vacancy to {@code target/benchmark/<label>.jsonl} and prints a summary.
 */
@Tag("benchmark")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = { "spring.ai.anthropic.api-key=${ANTHROPIC_API_KEY}",
				"spring.ai.anthropic.chat.model=${ANTHROPIC_MODEL:claude-sonnet-5-5}",
				"spring.ai.anthropic.chat.max-tokens=4096" })
class MatchBenchmarkTest {

	private static final JsonMapper JSON = JsonMapper.shared();

	@Autowired
	private ChatModel chatModel;

	@Autowired
	private Prompts prompts;

	@Autowired
	private Validator validator;

	@Autowired
	private CandidateProfileRepository profiles;

	@Value("${spring.ai.anthropic.chat.model}")
	private String modelName;

	@Test
	void measuresMatchOnEveryVacancy() throws IOException {
		String label = System.getProperty("benchmark.label", "run");
		Path out = Path.of("target/benchmark/" + label + ".jsonl");
		Files.createDirectories(out.getParent());
		Files.deleteIfExists(out);
		List<Measurement> measurements = new ArrayList<>();
		for (EvalCase evalCase : EvalDataset.load()) {
			Measurement measurement = measure(evalCase);
			measurements.add(measurement);
			Files.writeString(out, JSON.writeValueAsString(measurement) + "\n", StandardOpenOption.CREATE,
					StandardOpenOption.APPEND);
			System.out.printf(Locale.ROOT, "%s · %.1f s · %d calls · %d in · %d out%s%n", evalCase.name(),
					measurement.wallMs() / 1000.0, measurement.calls().size(), measurement.inputTokens(),
					measurement.outputTokens(), measurement.error() == null ? "" : " · " + measurement.error());
		}
		long input = measurements.stream().mapToLong(Measurement::inputTokens).sum();
		long output = measurements.stream().mapToLong(Measurement::outputTokens).sum();
		RunInfo.Price price = RunInfo.PRICES.get(modelName);
		System.out.printf(Locale.ROOT, "BENCHMARK %s: %d matches, mean %.1f s, %d input and %d output tokens, $%s%n",
				label, measurements.size(), measurements.stream().mapToLong(Measurement::wallMs).average().orElse(0) / 1000,
				input, output, price == null ? "?" : price.cost(input, output));
	}

	private Measurement measure(EvalCase evalCase) {
		RecordingModel model = new RecordingModel(chatModel);
		MatchService service = matchService(model);
		long start = System.nanoTime();
		String error = null;
		try {
			service.match(evalCase.text());
		}
		catch (RuntimeException ex) {
			error = ex.getClass().getSimpleName() + ": " + ex.getMessage();
		}
		long wallMs = (System.nanoTime() - start) / 1_000_000;
		List<ToolArgument> arguments = model.calls()
			.stream()
			.flatMap(call -> call.toolCalls().stream())
			.filter(toolCall -> toolCall.name().equals("parseVacancy"))
			.map(toolCall -> ToolArgument.of(toolCall.arguments(), evalCase.text()))
			.toList();
		return new Measurement(evalCase.name(), wallMs, model.calls(), arguments, error);
	}

	private MatchService matchService(ChatModel model) {
		VacancyParser parser = new VacancyParser(ChatClient.builder(model), prompts, validator,
				StructuredOutputMode.NATIVE);
		return new MatchService(ChatClient.builder(model), prompts, validator, parser, profiles);
	}

	/**
	 * One match.
	 *
	 * @param vacancy the dataset name of the vacancy
	 * @param wallMs how long {@link MatchService#match} took
	 * @param calls every model call, the parser's included, in order
	 * @param parseArguments the text arguments the model passed to {@code parseVacancy}, compared with the vacancy
	 * @param error the exception the match ended with, or {@code null}
	 */
	record Measurement(String vacancy, long wallMs, List<Call> calls, List<ToolArgument> parseArguments,
			@Nullable String error) {

		long inputTokens() {
			return calls.stream().mapToLong(Call::inputTokens).sum();
		}

		long outputTokens() {
			return calls.stream().mapToLong(Call::outputTokens).sum();
		}
	}

	/**
	 * One model call.
	 *
	 * @param inputTokens the prompt tokens the provider reported
	 * @param outputTokens the completion tokens the provider reported
	 * @param durationMs how long the call took
	 * @param toolCalls the tools the answer asked for
	 */
	record Call(int inputTokens, int outputTokens, long durationMs, List<ToolCall> toolCalls) {
	}

	/**
	 * A tool call in an answer.
	 *
	 * @param name the tool name
	 * @param arguments the arguments as the model wrote them, as JSON
	 */
	record ToolCall(String name, String arguments) {
	}

	/**
	 * How the text passed to {@code parseVacancy} compares with the vacancy.
	 *
	 * @param chars the length of the passed text
	 * @param vacancyChars the length of the vacancy text
	 * @param identical whether the passed text equals the vacancy text
	 * @param identicalIgnoringWhitespace whether they are equal once all whitespace is removed
	 */
	record ToolArgument(int chars, int vacancyChars, boolean identical, boolean identicalIgnoringWhitespace) {

		static ToolArgument of(String argumentsJson, String vacancyText) {
			String text = JSON.readTree(argumentsJson).path("text").asString("");
			return new ToolArgument(text.length(), vacancyText.length(), text.equals(vacancyText),
					text.replaceAll("\\s+", "").equals(vacancyText.replaceAll("\\s+", "")));
		}
	}

	/** Passes calls to the real model and keeps the usage, duration and tool calls of each. */
	private static final class RecordingModel implements ChatModel {

		private final ChatModel delegate;

		private final List<Call> calls = new ArrayList<>();

		RecordingModel(ChatModel delegate) {
			this.delegate = delegate;
		}

		@Override
		public ChatResponse call(Prompt prompt) {
			long start = System.nanoTime();
			ChatResponse response = delegate.call(prompt);
			long durationMs = (System.nanoTime() - start) / 1_000_000;
			Usage usage = response.getMetadata().getUsage();
			List<ToolCall> toolCalls = response.getResults()
				.stream()
				.flatMap(generation -> generation.getOutput().getToolCalls().stream())
				.map((AssistantMessage.ToolCall toolCall) -> new ToolCall(toolCall.name(), toolCall.arguments()))
				.toList();
			calls.add(new Call(orZero(usage.getPromptTokens()), orZero(usage.getCompletionTokens()), durationMs,
					toolCalls));
			return response;
		}

		@Override
		public ChatOptions getOptions() {
			return delegate.getOptions();
		}

		@Override
		public ChatOptions getDefaultOptions() {
			return delegate.getDefaultOptions();
		}

		List<Call> calls() {
			return List.copyOf(calls);
		}

		private static int orZero(@Nullable Integer tokens) {
			return tokens == null ? 0 : tokens;
		}
	}
}
