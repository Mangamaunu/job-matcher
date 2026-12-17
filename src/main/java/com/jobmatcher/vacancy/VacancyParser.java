package com.jobmatcher.vacancy;

import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.llm.RawAnswer;
import com.jobmatcher.llm.RawAnswerConverter;
import com.jobmatcher.prompt.Prompts;
import jakarta.validation.Validator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Extracts a {@link Vacancy} from vacancy text with the chat model. The {@link StructuredOutputMode} decides how the
 * answer's JSON schema reaches the model; {@code job-matcher.parser.structured-output} sets it, native by default. An
 * answer that can't be read as a {@code Vacancy} or fails Bean Validation is sent back to the model once, together
 * with its errors, for correction.
 */
@Service
public class VacancyParser {

	private static final Logger log = LoggerFactory.getLogger(VacancyParser.class);

	private static final RawAnswerConverter<Vacancy> CONVERTER = new RawAnswerConverter<>(Vacancy.class);

	private final ChatClient chatClient;

	private final Prompts prompts;

	private final Validator validator;

	private final StructuredOutputMode structuredOutputMode;

	private final String systemPrompt;

	/** Uses the configured structured-output mode and the standard system prompt. */
	@Autowired
	public VacancyParser(ChatClient.Builder chatClientBuilder, Prompts prompts, Validator validator,
			@Value("${job-matcher.parser.structured-output:native}") StructuredOutputMode structuredOutputMode) {
		this(chatClientBuilder, prompts, validator, structuredOutputMode, prompts.vacancyParseSystem());
	}

	/**
	 * For experiments that compare structured-output modes and system prompts.
	 *
	 * @param systemPrompt the rendered system prompt to send instead of {@code vacancy-parse-system.st}
	 */
	public VacancyParser(ChatClient.Builder chatClientBuilder, Prompts prompts, Validator validator,
			StructuredOutputMode structuredOutputMode, String systemPrompt) {
		this.chatClient = chatClientBuilder.build();
		this.prompts = prompts;
		this.validator = validator;
		this.structuredOutputMode = Objects.requireNonNull(structuredOutputMode);
		this.systemPrompt = Objects.requireNonNull(systemPrompt);
	}

	/**
	 * Parses the vacancy text. If the first answer has errors, asks the model once more with the conversation so far
	 * and the list of errors.
	 *
	 * @throws VacancyParsingException if the corrected answer still has errors
	 * @throws NoModelAnswerException if the model returns no answer
	 */
	public Vacancy parse(String text) {
		ParseReport report = parseWithReport(text);
		if (report.vacancy() == null) {
			throw new VacancyParsingException(report.attempts().getLast().errors());
		}
		return report.vacancy();
	}

	/**
	 * Parses the vacancy text like {@link #parse}, but reports how each attempt turned out and returns a report without
	 * a vacancy instead of throwing when the corrected answer still has errors.
	 *
	 * @throws NoModelAnswerException if the model returns no answer
	 */
	public ParseReport parseWithReport(String text) {
		String user = prompts.vacancyParseUser(text);
		List<Attempt> attempts = new ArrayList<>();

		Answer first = ask(1, request -> request.system(systemPrompt).user(user));
		attempts.add(new Attempt(1, first.result(), first.errors()));
		if (first.result() == AttemptResult.VALID) {
			log.debug("Vacancy parsed on attempt 1");
			return new ParseReport(first.vacancy(), attempts);
		}
		log.warn("Vacancy attempt 1 failed with {} error(s), retrying: {}", first.errors().size(), first.errors());

		Answer second = ask(2, request -> request.system(systemPrompt)
			.messages(new UserMessage(user), new AssistantMessage(first.text()))
			.user(prompts.validationFix(first.errors())));
		attempts.add(new Attempt(2, second.result(), second.errors()));
		if (second.result() == AttemptResult.VALID) {
			log.info("Vacancy parsed on attempt 2 after correcting: {}", first.errors());
			return new ParseReport(second.vacancy(), attempts);
		}
		log.warn("Vacancy attempt 2 failed with {} error(s), giving up: {}", second.errors().size(), second.errors());
		return new ParseReport(null, attempts);
	}

	private Answer ask(int attempt, UnaryOperator<ChatClient.ChatClientRequestSpec> messages) {
		ChatClient.ChatClientRequestSpec request = chatClient.prompt();
		if (structuredOutputMode == StructuredOutputMode.NATIVE) {
			request = request.advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT);
		}
		RawAnswer<Vacancy> raw = messages.apply(request)
			.call()
			.entity(CONVERTER);
		if (raw == null || raw.text().isBlank()) {
			log.warn("Vacancy attempt {} returned no answer", attempt);
			throw new NoModelAnswerException("The model returned no answer on attempt " + attempt);
		}
		log.debug("Vacancy attempt {} answer: {}", attempt, raw.text());
		if (raw.value() == null) {
			return new Answer(raw.text(), null, AttemptResult.UNREADABLE,
					List.of("(response): " + raw.conversionError()));
		}
		List<String> errors = validator.validate(raw.value())
			.stream()
			.map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
			.sorted()
			.toList();
		return new Answer(raw.text(), raw.value(), errors.isEmpty() ? AttemptResult.VALID : AttemptResult.INVALID,
				errors);
	}

	/**
	 * The model's answer after conversion and validation.
	 *
	 * @param text the answer as the model returned it
	 * @param vacancy the converted answer, or {@code null} if it couldn't be read
	 * @param result how the answer turned out
	 * @param errors {@code path: message} lines for everything wrong with the answer; empty if it is valid
	 */
	private record Answer(String text, @Nullable Vacancy vacancy, AttemptResult result, List<String> errors) {
	}
}
