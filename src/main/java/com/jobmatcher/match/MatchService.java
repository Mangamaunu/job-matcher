package com.jobmatcher.match;

import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.llm.RawAnswer;
import com.jobmatcher.llm.RawAnswerConverter;
import com.jobmatcher.profile.CandidateProfile;
import com.jobmatcher.profile.CandidateProfileRepository;
import com.jobmatcher.prompt.Prompts;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.VacancyParser;
import com.jobmatcher.vacancy.VacancyParsingException;
import jakarta.validation.Validator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.AdvisorParams;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Assesses how well a vacancy fits the candidate. A workflow with fixed steps, not an agent: the service parses the
 * vacancy with the {@link VacancyParser}, loads the candidate profile and puts both into the prompt next to the
 * vacancy text, so the model only has to compare them. The answer must pass Bean Validation and the
 * {@link QuoteVerifier}; if it doesn't, it is sent back to the model once, together with its errors, for correction.
 */
@Service
public class MatchService {

	private static final Logger log = LoggerFactory.getLogger(MatchService.class);

	private static final RawAnswerConverter<MatchResult> CONVERTER = new RawAnswerConverter<>(MatchResult.class);

	private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

	private final ChatClient chatClient;

	private final Prompts prompts;

	private final Validator validator;

	private final VacancyParser vacancyParser;

	private final CandidateProfileRepository candidateProfileRepository;

	public MatchService(ChatClient.Builder chatClientBuilder, Prompts prompts, Validator validator,
			VacancyParser vacancyParser, CandidateProfileRepository candidateProfileRepository) {
		this.chatClient = chatClientBuilder.build();
		this.prompts = prompts;
		this.validator = validator;
		this.vacancyParser = vacancyParser;
		this.candidateProfileRepository = candidateProfileRepository;
	}

	/**
	 * Matches the vacancy against the candidate. If the first answer has errors, asks the model once more with the
	 * conversation so far and the list of errors.
	 *
	 * @throws VacancyParsingException if the vacancy can't be parsed
	 * @throws MatchValidationException if the corrected answer still has errors
	 * @throws NoModelAnswerException if the model returns no answer
	 */
	public MatchResult match(String vacancyText) {
		Vacancy vacancy = vacancyParser.parse(vacancyText);
		CandidateProfile profile = candidateProfileRepository.get();
		List<Message> conversation = List.of(new SystemMessage(prompts.matchSystem()), new UserMessage(prompts
			.matchUser(vacancyText, JSON_MAPPER.writeValueAsString(vacancy), JSON_MAPPER.writeValueAsString(profile))));

		Answer first = ask(1, conversation, vacancyText);
		if (first.errors().isEmpty()) {
			log.debug("Match done on attempt 1");
			return first.result();
		}
		log.warn("Match attempt 1 failed with {} error(s), retrying: {}", first.errors().size(), first.errors());

		List<Message> retry = new ArrayList<>(conversation);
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

	private Answer ask(int attempt, List<Message> conversation, String vacancyText) {
		RawAnswer<MatchResult> raw = chatClient.prompt()
			.messages(conversation)
			.advisors(AdvisorParams.ENABLE_NATIVE_STRUCTURED_OUTPUT)
			.call()
			.entity(CONVERTER);
		if (raw == null || raw.text().isBlank()) {
			log.warn("Match attempt {} returned no answer", attempt);
			throw new NoModelAnswerException("The model returned no answer on attempt " + attempt);
		}
		log.debug("Match attempt {} answer: {}", attempt, raw.text());
		return new Answer(raw.text(), raw.value(), errors(raw, vacancyText));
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

	/**
	 * The model's answer after conversion and validation.
	 *
	 * @param text the answer as the model returned it
	 * @param result the converted answer, or {@code null} if it couldn't be read
	 * @param errors {@code path: message} lines for everything wrong with the answer; empty if it is valid
	 */
	private record Answer(String text, @Nullable MatchResult result, List<String> errors) {
	}
}
