package com.jobmatcher.match;

import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.llm.RawAnswer;
import com.jobmatcher.llm.RawAnswerConverter;
import com.jobmatcher.prompt.Prompts;
import com.jobmatcher.tools.VacancyTools;
import jakarta.validation.Validator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Assesses how well a vacancy fits the candidate. The model gets the vacancy text and the {@link VacancyTools}; the
 * tool calls are executed here, not by Spring AI's tool-calling advisor, so the loop is visible and capped. The final
 * answer must pass Bean Validation and the {@link QuoteVerifier}; if it doesn't, it is sent back to the model once,
 * together with its errors, for correction.
 */
@Service
public class MatchService {

	private static final Logger log = LoggerFactory.getLogger(MatchService.class);

	/** Model calls allowed per attempt, tool-call rounds included. */
	static final int MAX_MODEL_CALLS = 5;

	private static final RawAnswerConverter<MatchResult> CONVERTER = new RawAnswerConverter<>(MatchResult.class);

	private final ChatClient chatClient;

	private final Prompts prompts;

	private final Validator validator;

	private final ToolCallingManager toolCallingManager;

	private final List<ToolCallback> tools;

	public MatchService(ChatClient.Builder chatClientBuilder, Prompts prompts, Validator validator,
			ToolCallingManager toolCallingManager, VacancyTools vacancyTools) {
		this.chatClient = chatClientBuilder.build();
		this.prompts = prompts;
		this.validator = validator;
		this.toolCallingManager = toolCallingManager;
		this.tools = List.of(ToolCallbacks.from(vacancyTools));
	}

	/**
	 * Matches the vacancy against the candidate. If the first answer has errors, asks the model once more with the
	 * conversation so far and the list of errors.
	 *
	 * @throws MatchValidationException if the corrected answer still has errors
	 * @throws NoModelAnswerException if the model returns no answer, or none within {@link #MAX_MODEL_CALLS} calls
	 */
	public MatchResult match(String vacancyText) {
		List<Message> conversation = List.of(new SystemMessage(prompts.matchSystem()),
				new UserMessage(prompts.matchUser(vacancyText)));

		Answer first = ask(1, conversation, vacancyText);
		if (first.errors().isEmpty()) {
			log.debug("Match done on attempt 1");
			return first.result();
		}
		log.warn("Match attempt 1 failed with {} error(s), retrying: {}", first.errors().size(), first.errors());

		List<Message> retry = new ArrayList<>(first.conversation());
		retry.add(new AssistantMessage(first.text()));
		retry.add(new UserMessage(prompts.validationFix(first.errors())));
		Answer second = ask(2, retry, vacancyText);
		if (second.errors().isEmpty()) {
			log.info("Match done on attempt 2 after correcting: {}", first.errors());
			return second.result();
		}
		log.warn("Match attempt 2 failed with {} error(s), giving up: {}", second.errors().size(), second.errors());
		throw new MatchValidationException(second.errors());
	}

	/**
	 * Calls the model with the conversation, executes the tool calls it asks for and calls it again, until it gives a
	 * final answer; then validates the answer.
	 */
	private Answer ask(int attempt, List<Message> conversation, String vacancyText) {
		List<Message> history = conversation;
		for (int call = 1; call <= MAX_MODEL_CALLS; call++) {
			ResponseEntity<ChatResponse, RawAnswer<MatchResult>> response = chatClient.prompt()
				.messages(history)
				.tools(tools)
				.advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
				.advisors(AdvisorParams.toolCallingAdvisorAutoRegister(false))
				.call()
				.responseEntity(CONVERTER);
			ChatResponse chatResponse = response.response();
			if (chatResponse != null && chatResponse.hasToolCalls()) {
				log.debug("Match attempt {}, call {}: executing tools {}", attempt, call, toolNames(chatResponse));
				Prompt prompt = new Prompt(history, ToolCallingChatOptions.builder().toolCallbacks(tools).build());
				history = toolCallingManager.executeToolCalls(prompt, chatResponse).conversationHistory();
				continue;
			}
			RawAnswer<MatchResult> raw = response.entity();
			if (raw == null || raw.text().isBlank()) {
				log.warn("Match attempt {}, call {} returned no answer", attempt, call);
				throw new NoModelAnswerException("The model returned no answer on attempt " + attempt);
			}
			log.debug("Match attempt {}, call {} answer: {}", attempt, call, raw.text());
			return new Answer(history, raw.text(), raw.value(), errors(raw, vacancyText));
		}
		log.warn("Match attempt {} reached {} model calls without a final answer", attempt, MAX_MODEL_CALLS);
		throw new NoModelAnswerException(
				"No final answer within " + MAX_MODEL_CALLS + " model calls on attempt " + attempt);
	}

	private List<String> errors(RawAnswer<MatchResult> raw, String vacancyText) {
		MatchResult result = raw.value();
		if (result == null) {
			return List.of("(response): " + raw.conversionError());
		}
		Stream<String> violations = validator.validate(result)
			.stream()
			.map(violation -> violation.getPropertyPath() + ": " + violation.getMessage());
		return Stream.concat(violations, QuoteVerifier.verify(result, vacancyText).stream()).sorted().toList();
	}

	private static List<String> toolNames(ChatResponse response) {
		return response.getResults()
			.stream()
			.flatMap(generation -> generation.getOutput().getToolCalls().stream())
			.map(AssistantMessage.ToolCall::name)
			.toList();
	}

	/**
	 * The model's final answer after conversion and validation.
	 *
	 * @param conversation the messages that led to the answer, tool calls and results included
	 * @param text the answer as the model returned it
	 * @param result the converted answer, or {@code null} if it couldn't be read
	 * @param errors {@code path: message} lines for everything wrong with the answer; empty if it is valid
	 */
	private record Answer(List<Message> conversation, String text, @Nullable MatchResult result, List<String> errors) {
	}
}
