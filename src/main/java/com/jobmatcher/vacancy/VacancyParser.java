package com.jobmatcher.vacancy;

import com.jobmatcher.prompt.Prompts;
import jakarta.validation.Validator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.converter.StructuredOutputConverter;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Extracts a {@link Vacancy} from vacancy text with the chat model, using the provider's native structured output where
 * it is supported. An answer that can't be read as a {@code Vacancy} or fails Bean Validation is sent back to the model
 * once, together with its errors, for correction.
 */
@Service
public class VacancyParser {

	private static final Logger log = LoggerFactory.getLogger(VacancyParser.class);

	private final ChatClient chatClient;

	private final Prompts prompts;

	private final Validator validator;

	public VacancyParser(ChatClient.Builder chatClientBuilder, Prompts prompts, Validator validator) {
		this.chatClient = chatClientBuilder.build();
		this.prompts = prompts;
		this.validator = validator;
	}

	/**
	 * Parses the vacancy text. If the first answer has errors, asks the model once more with the conversation so far
	 * and the list of errors.
	 *
	 * @throws VacancyParsingException if the corrected answer still has errors
	 * @throws NoModelAnswerException if the model returns no answer
	 */
	public Vacancy parse(String text) {
		String system = prompts.vacancyParseSystem();
		String user = prompts.vacancyParseUser(text);

		Answer first = ask(1, request -> request.system(system).user(user));
		if (first.errors().isEmpty()) {
			log.debug("Vacancy parsed on attempt 1");
			return first.vacancy();
		}
		log.warn("Vacancy attempt 1 failed with {} error(s), retrying: {}", first.errors().size(), first.errors());

		Answer second = ask(2, request -> request.system(system)
			.messages(new UserMessage(user), new AssistantMessage(first.text()))
			.user(prompts.validationFix(first.errors())));
		if (second.errors().isEmpty()) {
			log.info("Vacancy parsed on attempt 2 after correcting: {}", first.errors());
			return second.vacancy();
		}
		log.warn("Vacancy attempt 2 failed with {} error(s), giving up: {}", second.errors().size(), second.errors());
		throw new VacancyParsingException(second.errors());
	}

	private Answer ask(int attempt, UnaryOperator<ChatClient.ChatClientRequestSpec> messages) {
		RawAnswer raw = messages.apply(chatClient.prompt().advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT))
			.call()
			.entity(new RawAnswerConverter());
		if (raw == null || raw.text().isBlank()) {
			log.warn("Vacancy attempt {} returned no answer", attempt);
			throw new NoModelAnswerException("The model returned no answer on attempt " + attempt);
		}
		log.debug("Vacancy attempt {} answer: {}", attempt, raw.text());
		if (raw.vacancy() == null) {
			return new Answer(raw.text(), null, List.of("(response): " + raw.conversionError()));
		}
		List<String> errors = validator.validate(raw.vacancy())
			.stream()
			.map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
			.sorted()
			.toList();
		return new Answer(raw.text(), raw.vacancy(), errors);
	}

	/**
	 * The model's answer after conversion and validation.
	 *
	 * @param text the answer as the model returned it
	 * @param vacancy the converted answer, or {@code null} if it couldn't be read
	 * @param errors {@code path: message} lines for everything wrong with the answer; empty if it is valid
	 */
	private record Answer(String text, @Nullable Vacancy vacancy, List<String> errors) {
	}

	/**
	 * The model's answer before validation.
	 *
	 * @param text the answer as the model returned it
	 * @param vacancy the converted answer, or {@code null} if it couldn't be read as a {@code Vacancy}
	 * @param conversionError why the conversion failed, or {@code null} if it succeeded
	 */
	private record RawAnswer(String text, @Nullable Vacancy vacancy, @Nullable String conversionError) {
	}

	/**
	 * Offers the {@link Vacancy} schema and format to the model like {@link BeanOutputConverter} does, but keeps the
	 * answer's text and turns a conversion failure into a {@link RawAnswer} instead of an exception.
	 */
	private static final class RawAnswerConverter implements StructuredOutputConverter<RawAnswer> {

		private static final BeanOutputConverter<Vacancy> VACANCY_CONVERTER = new BeanOutputConverter<>(Vacancy.class);

		@Override
		public String getFormat() {
			return VACANCY_CONVERTER.getFormat();
		}

		@Override
		public String getJsonSchema() {
			return VACANCY_CONVERTER.getJsonSchema();
		}

		@Override
		public RawAnswer convert(String text) {
			try {
				return new RawAnswer(text, VACANCY_CONVERTER.convert(text), null);
			}
			catch (RuntimeException ex) {
				return new RawAnswer(text, null, "could not be read as the requested JSON object: "
						+ ex.getMessage().lines().findFirst().orElse(ex.getClass().getSimpleName()));
			}
		}
	}
}
