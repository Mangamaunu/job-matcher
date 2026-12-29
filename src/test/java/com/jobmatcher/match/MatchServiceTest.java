package com.jobmatcher.match;

import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.llm.RawAnswerConverter;
import com.jobmatcher.profile.CandidateProfile;
import com.jobmatcher.profile.CandidateProfileRepository;
import com.jobmatcher.testsupport.TestPrompts;
import com.jobmatcher.vacancy.Grade;
import com.jobmatcher.vacancy.StructuredOutputMode;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.VacancyParser;
import com.jobmatcher.vacancy.VacancyParsingException;
import com.jobmatcher.vacancy.WorkFormat;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.StructuredOutputChatOptions;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static com.jobmatcher.testsupport.ChatResponses.mockChatModel;
import static com.jobmatcher.testsupport.ChatResponses.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MatchServiceTest {

	private static final String VACANCY_TEXT = "Senior Java Engineer at Acme. We don’t hire juniors. Must know Kafka. "
			+ "Fully remote.";

	private static final String VALID = answer("Must know Kafka");

	private static final String VALID_VACANCY = """
			{"title":"Senior Java Engineer","company":"Acme","workFormat":"REMOTE","grade":"SENIOR",
			 "requiredSkills":["Java"],"niceToHaveSkills":[],"languages":[]}""";

	private static final String BLANK_TITLE_VACANCY = """
			{"title":"","company":"Acme","workFormat":"REMOTE",
			 "requiredSkills":["Java"],"niceToHaveSkills":[],"languages":[]}""";

	/** Valid JSON for a {@link MatchResult}, but the gap's quote isn't in the vacancy text. */
	private static final String INVENTED_QUOTE = answer("Kafka experience is required");

	private static ValidatorFactory validatorFactory;

	private ChatModel model;

	private CandidateProfileRepository profileRepository;

	private VacancyParser vacancyParser;

	private MatchService service;

	@BeforeAll
	static void createValidatorFactory() {
		validatorFactory = Validation.buildDefaultValidatorFactory();
	}

	@AfterAll
	static void closeValidatorFactory() {
		validatorFactory.close();
	}

	@BeforeEach
	void createService() {
		model = mockChatModel();
		profileRepository = mock(CandidateProfileRepository.class);
		vacancyParser = mock(VacancyParser.class);
		when(profileRepository.get()).thenReturn(new CandidateProfile("Jane Doe", "Backend engineer", "Barcelona, Spain",
				8, Grade.SENIOR, List.of("Java"), List.of(), List.of(), List.of(), null));
		when(vacancyParser.parse(VACANCY_TEXT)).thenReturn(new Vacancy("Senior Java Engineer", "Acme", null,
				WorkFormat.REMOTE, Grade.SENIOR, null, List.of("Java", "Kafka"), List.of(), List.of(), null));
		service = new MatchService(ChatClient.builder(model), TestPrompts.load(), validatorFactory.getValidator(),
				vacancyParser, profileRepository);
	}

	@Test
	void putsProfileParsedVacancyAndTextIntoOnePrompt() {
		when(model.call(any(Prompt.class))).thenReturn(text(VALID));

		MatchResult result = service.match(VACANCY_TEXT);

		assertThat(result.score()).isEqualTo(60);
		assertThat(result.recommendation()).isEqualTo(Recommendation.APPLY_WITH_CAVEATS);
		assertThat(result.gaps()).extracting(Evidence::quote).containsExactly("Must know Kafka");
		verify(vacancyParser, times(1)).parse(VACANCY_TEXT);

		List<Message> messages = prompts(1).getFirst().getInstructions();
		assertThat(messages).extracting(Message::getMessageType).containsExactly(MessageType.SYSTEM, MessageType.USER);
		assertThat(messages.getLast().getText()).contains("\"headline\":\"Backend engineer\"")
			.contains("\"requiredSkills\":[\"Java\",\"Kafka\"]")
			.contains("\"grade\":\"SENIOR\"")
			.contains("<vacancy>\n" + VACANCY_TEXT + "\n</vacancy>");
	}

	@Test
	void retriesQuoteNotFoundInVacancyWithTheConversation() {
		when(model.call(any(Prompt.class))).thenReturn(text(INVENTED_QUOTE), text(VALID));

		MatchResult result = service.match(VACANCY_TEXT);

		assertThat(result.gaps()).extracting(Evidence::quote).containsExactly("Must know Kafka");
		verify(vacancyParser, times(1)).parse(VACANCY_TEXT);

		List<Message> retry = prompts(2).get(1).getInstructions();
		assertThat(retry).extracting(Message::getMessageType)
			.containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.USER);
		assertThat(retry.get(2).getText()).isEqualTo(INVENTED_QUOTE);
		assertThat(retry.getLast().getText()).contains("gaps[0].quote: not found in the vacancy text");
	}

	@Test
	void throwsWhenQuoteIsStillNotFoundAfterRetry() {
		when(model.call(any(Prompt.class))).thenReturn(text(INVENTED_QUOTE), text(INVENTED_QUOTE));

		assertThatExceptionOfType(MatchValidationException.class).isThrownBy(() -> service.match(VACANCY_TEXT))
			.satisfies(ex -> assertThat(ex.getErrors()).containsExactly(
					"gaps[0].quote: not found in the vacancy text; copy the passage exactly"));
		verify(model, times(2)).call(any(Prompt.class));
	}

	@Test
	void throwsWhenModelReturnsNoAnswer() {
		when(model.call(any(Prompt.class))).thenReturn(text(""));

		assertThatExceptionOfType(NoModelAnswerException.class).isThrownBy(() -> service.match(VACANCY_TEXT))
			.withMessageContaining("attempt 1");
	}

	@Test
	void doesNotCallTheModelWhenTheVacancyCannotBeParsed() {
		VacancyParsingException failure = new VacancyParsingException(List.of("title: must not be blank"));
		when(vacancyParser.parse(VACANCY_TEXT)).thenThrow(failure);

		assertThatThrownBy(() -> service.match(VACANCY_TEXT)).isSameAs(failure);
		verifyNoInteractions(model);
	}

	/** The parse and the match each fail once, and the match fails again: the most model calls one match makes. */
	@Test
	void makesAtMostFourModelCalls() {
		VacancyParser realParser = new VacancyParser(ChatClient.builder(model), TestPrompts.load(),
				validatorFactory.getValidator(), StructuredOutputMode.NATIVE);
		MatchService withRealParser = new MatchService(ChatClient.builder(model), TestPrompts.load(),
				validatorFactory.getValidator(), realParser, profileRepository);
		when(model.call(any(Prompt.class))).thenReturn(text(BLANK_TITLE_VACANCY), text(VALID_VACANCY),
				text(INVENTED_QUOTE), text(INVENTED_QUOTE));

		assertThatExceptionOfType(MatchValidationException.class).isThrownBy(() -> withRealParser.match(VACANCY_TEXT));
		verify(model, times(4)).call(any(Prompt.class));
	}

	/**
	 * Every call, the retry included, asks for the {@link MatchResult} schema as native structured output and offers
	 * no tools. Spring AI's Anthropic options drop the schema's {@code $schema} keyword.
	 */
	@Test
	void asksForMatchSchemaWithoutToolsOnEveryCall() {
		when(model.call(any(Prompt.class))).thenReturn(text(INVENTED_QUOTE), text(VALID));
		JsonMapper json = JsonMapper.shared();
		ObjectNode expectedSchema = (ObjectNode) json
			.readTree(new RawAnswerConverter<>(MatchResult.class).getJsonSchema());
		expectedSchema.remove("$schema");

		service.match(VACANCY_TEXT);

		assertThat(prompts(2)).allSatisfy(prompt -> {
			assertThat(prompt.getOptions()).isInstanceOfSatisfying(StructuredOutputChatOptions.class,
					options -> assertThat(json.readTree(options.getOutputSchema())).isEqualTo(expectedSchema));
			assertThat(prompt.getOptions()).isInstanceOfSatisfying(ToolCallingChatOptions.class,
					options -> assertThat(options.getToolCallbacks()).isNullOrEmpty());
		});
	}

	/**
	 * A complete {@link MatchResult} answer whose gap quotes {@code gapQuote}; its other quotes occur in the vacancy
	 * text, the last one with different case, spacing and apostrophe.
	 */
	private static String answer(String gapQuote) {
		return """
				{"score":60,
				 "matchedSkills":[{"point":"Java","quote":"Senior Java Engineer"}],
				 "gaps":[{"point":"No Kafka in the profile","quote":"%s"}],
				 "redFlags":[],
				 "recommendation":"APPLY_WITH_CAVEATS",
				 "recommendationRationale":{"point":"Strong Java, missing Kafka","quote":"we don't  HIRE juniors"}}"""
			.formatted(gapQuote);
	}

	private List<Prompt> prompts(int calls) {
		ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
		verify(model, times(calls)).call(captor.capture());
		return captor.getAllValues();
	}
}
