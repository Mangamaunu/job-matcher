package com.jobmatcher.eval;

import org.jspecify.annotations.Nullable;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static com.jobmatcher.testsupport.ChatResponses.text;

/**
 * The model's answers to one vacancy, in call order: one answer, or two when the parser asked for a correction. The
 * live eval records them in {@code src/test/resources/eval/recorded/NN-company.json}; the offline eval replays them.
 *
 * @param model the model that answered, as the provider reported it
 * @param recordedOn the date of the recording, e.g. {@code 2026-12-15}
 * @param answers the text of each answer
 */
public record RecordedAnswers(String model, String recordedOn, List<String> answers) {

	/** Where the live eval writes recordings, relative to the project folder that Maven runs the tests in. */
	public static final Path SOURCE_FOLDER = Path.of("src/test/resources/eval/recorded");

	private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

	/** Reads the recording of the vacancy from the classpath, or returns {@code null} if there is none. */
	public static @Nullable RecordedAnswers load(String vacancy) {
		ClassPathResource resource = new ClassPathResource("eval/recorded/" + vacancy + ".json");
		if (!resource.exists()) {
			return null;
		}
		try (InputStream in = resource.getInputStream()) {
			return JSON_MAPPER.readValue(in, RecordedAnswers.class);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not read the recording of " + vacancy, ex);
		}
	}

	/** Writes the recording to {@link #SOURCE_FOLDER}, replacing an earlier one. */
	public void save(String vacancy) {
		try {
			Files.createDirectories(SOURCE_FOLDER);
			Files.writeString(SOURCE_FOLDER.resolve(vacancy + ".json"),
					JSON_MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(this) + "\n");
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not write the recording of " + vacancy, ex);
		}
	}

	/** A {@link ChatModel} that returns these answers in order, and fails if asked for more. */
	public ReplayingChatModel replay() {
		return new ReplayingChatModel(this);
	}

	/** Replays a recording; see {@link RecordedAnswers#replay()}. */
	public static final class ReplayingChatModel implements ChatModel {

		private final RecordedAnswers recording;

		private final ChatOptions options;

		private int calls;

		ReplayingChatModel(RecordedAnswers recording) {
			this.recording = recording;
			this.options = AnthropicChatOptions.builder().build();
		}

		@Override
		public ChatResponse call(Prompt prompt) {
			if (calls >= recording.answers().size()) {
				throw new IllegalStateException("The parser made call " + (calls + 1) + ", but only "
						+ recording.answers().size() + " answer(s) were recorded; record the eval again");
			}
			return text(recording.answers().get(calls++));
		}

		@Override
		public ChatOptions getOptions() {
			return options;
		}

		@Override
		public ChatOptions getDefaultOptions() {
			return options;
		}

		public int calls() {
			return calls;
		}
	}

	/** Passes calls to a real model and keeps the text, token usage and duration of each answer. */
	public static final class RecordingChatModel implements ChatModel {

		private final ChatModel delegate;

		private final List<Call> calls = new ArrayList<>();

		private String model = "unknown";

		public RecordingChatModel(ChatModel delegate) {
			this.delegate = delegate;
		}

		@Override
		public ChatResponse call(Prompt prompt) {
			long start = System.nanoTime();
			ChatResponse response = delegate.call(prompt);
			long durationMs = (System.nanoTime() - start) / 1_000_000;
			Usage usage = response.getMetadata().getUsage();
			calls.add(new Call(response.getResult() != null ? response.getResult().getOutput().getText() : "",
					orZero(usage.getPromptTokens()), orZero(usage.getCompletionTokens()), durationMs));
			if (response.getMetadata().getModel() != null && !response.getMetadata().getModel().isBlank()) {
				model = response.getMetadata().getModel();
			}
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

		/** The answers so far, in call order. A call that failed has no entry. */
		public List<Call> calls() {
			return List.copyOf(calls);
		}

		/** The text of each answer so far, in call order. */
		public List<String> answers() {
			return calls.stream().map(Call::text).toList();
		}

		public RecordedAnswers recording(String recordedOn) {
			return new RecordedAnswers(model, recordedOn, answers());
		}

		private static int orZero(@Nullable Integer tokens) {
			return tokens == null ? 0 : tokens;
		}
	}

	/**
	 * One answer of the model.
	 *
	 * @param text the answer text, empty if the response had no result
	 * @param inputTokens the prompt tokens the provider reported, 0 if it reported none
	 * @param outputTokens the completion tokens the provider reported, 0 if it reported none
	 * @param durationMs how long the call took, including the provider client's own retries
	 */
	public record Call(String text, int inputTokens, int outputTokens, long durationMs) {
	}
}
