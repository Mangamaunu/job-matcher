package com.jobmatcher.match;

import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.llm.RawAnswerConverter;
import com.jobmatcher.profile.CandidateProfile;
import com.jobmatcher.profile.CandidateProfileRepository;
import com.jobmatcher.testsupport.TestPrompts;
import com.jobmatcher.tools.VacancyTools;
import com.jobmatcher.vacancy.Grade;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.VacancyParser;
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
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.StructuredOutputChatOptions;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static com.jobmatcher.testsupport.ChatResponses.mockChatModel;
import static com.jobmatcher.testsupport.ChatResponses.text;
import static com.jobmatcher.testsupport.ChatResponses.toolCall;
import static com.jobmatcher.testsupport.ChatResponses.toolCalls;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MatchServiceTest {

	private static final String VACANCY_TEXT = "Senior Java Engineer at Acme. We don’t hire juniors. Must know Kafka. "
			+ "Fully remote.";

	private static final String VALID = answer("Must know Kafka");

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
				ToolCallingManager.builder().build(), new VacancyTools(profileRepository, vacancyParser));
	}

	@Test
	void executesRequestedToolsThenReturnsFinalAnswer() {
		when(model.call(any(Prompt.class))).thenReturn(bothTools(), text(VALID));

		MatchResult result = service.match(VACANCY_TEXT);

		assertThat(result.score()).isEqualTo(60);
		assertThat(result.recommendation()).isEqualTo(Recommendation.APPLY_WITH_CAVEATS);
		assertThat(result.gaps()).extracting(Evidence::quote).containsExactly("Must know Kafka");
		verify(profileRepository, times(1)).get();
		verify(vacancyParser, times(1)).parse(VACANCY_TEXT);

		List<Message> second = prompts(2).get(1).getInstructions();
		assertThat(second).extracting(Message::getMessageType)
			.containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL);
		ToolResponseMessage toolResults = (ToolResponseMessage) second.getLast();
		assertThat(toolResults.getResponses()).extracting(ToolResponseMessage.ToolResponse::name)
			.containsExactly("getCandidateProfile", "parseVacancy");
		assertThat(toolResults.getResponses().getFirst().responseData()).contains("Backend engineer");
		assertThat(toolResults.getResponses().getLast().responseData()).contains("Kafka");
	}

	@Test
	void retriesQuoteNotFoundInVacancyWithTheWholeConversation() {
		when(model.call(any(Prompt.class))).thenReturn(bothTools(), text(INVENTED_QUOTE), text(VALID));

		MatchResult result = service.match(VACANCY_TEXT);

		assertThat(result.gaps()).extracting(Evidence::quote).containsExactly("Must know Kafka");
		verify(vacancyParser, times(1)).parse(VACANCY_TEXT);

		List<Message> retry = prompts(3).get(2).getInstructions();
		assertThat(retry).extracting(Message::getMessageType)
			.containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL,
					MessageType.ASSISTANT, MessageType.USER);
		assertThat(retry.get(4).getText()).isEqualTo(INVENTED_QUOTE);
		assertThat(retry.getLast().getText()).contains("gaps[0].quote: not found in the vacancy text");
	}

	@Test
	void throwsWhenQuoteIsStillNotFoundAfterRetry() {
		when(model.call(any(Prompt.class))).thenReturn(bothTools(), text(INVENTED_QUOTE), text(INVENTED_QUOTE));

		assertThatExceptionOfType(MatchValidationException.class).isThrownBy(() -> service.match(VACANCY_TEXT))
			.satisfies(ex -> assertThat(ex.getErrors()).containsExactly(
					"gaps[0].quote: not found in the vacancy text; copy the passage exactly"));
		verify(model, times(3)).call(any(Prompt.class));
	}

	@Test
	void stopsWhenModelKeepsCallingToolsPastTheCap() {
		when(model.call(any(Prompt.class))).thenAnswer(invocation -> toolCalls(toolCall("getCandidateProfile", "{}")));

		assertThatExceptionOfType(NoModelAnswerException.class).isThrownBy(() -> service.match(VACANCY_TEXT))
			.withMessageContaining("within " + MatchService.MAX_MODEL_CALLS + " model calls");
		verify(model, times(MatchService.MAX_MODEL_CALLS)).call(any(Prompt.class));
	}

	/**
	 * Every call, tool rounds and the retry included, offers both tools and asks for the {@link MatchResult} schema as
	 * native structured output. Spring AI's Anthropic options drop the schema's {@code $schema} keyword.
	 */
	@Test
	void offersToolsAndMatchSchemaOnEveryCall() {
		when(model.call(any(Prompt.class))).thenReturn(bothTools(), text(INVENTED_QUOTE), text(VALID));
		JsonMapper json = JsonMapper.shared();
		ObjectNode expectedSchema = (ObjectNode) json
			.readTree(new RawAnswerConverter<>(MatchResult.class).getJsonSchema());
		expectedSchema.remove("$schema");

		service.match(VACANCY_TEXT);

		assertThat(prompts(3)).allSatisfy(prompt -> {
			assertThat(prompt.getOptions()).isInstanceOfSatisfying(StructuredOutputChatOptions.class,
					options -> assertThat(json.readTree(options.getOutputSchema())).isEqualTo(expectedSchema));
			assertThat(prompt.getOptions()).isInstanceOfSatisfying(ToolCallingChatOptions.class,
					options -> assertThat(options.getToolCallbacks())
						.extracting(callback -> callback.getToolDefinition().name())
						.containsExactlyInAnyOrder("getCandidateProfile", "parseVacancy"));
		});
	}

	private static ChatResponse bothTools() {
		return toolCalls(toolCall("getCandidateProfile", "{}"),
				toolCall("parseVacancy", "{\"text\":\"" + VACANCY_TEXT + "\"}"));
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
