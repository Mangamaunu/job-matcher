package com.jobmatcher.vacancy;

import com.jobmatcher.llm.RawAnswerConverter;
import com.jobmatcher.testsupport.TestPrompts;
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
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static com.jobmatcher.testsupport.ChatResponses.mockChatModel;
import static com.jobmatcher.testsupport.ChatResponses.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VacancyParserTest {

	private static final String VACANCY_TEXT = "Senior Java Engineer at Acme. Fully remote. Must know Java.";

	private static final String VALID = """
			{"title":"Senior Java Engineer","company":"Acme","workFormat":"REMOTE","grade":"SENIOR",
			 "requiredSkills":["Java"],"niceToHaveSkills":[],"languages":[]}""";

	/** Valid JSON for a {@link Vacancy}, but the title is blank. */
	private static final String BLANK_TITLE = """
			{"title":"","company":"Acme","workFormat":"REMOTE",
			 "requiredSkills":["Java"],"niceToHaveSkills":[],"languages":[]}""";

	private static ValidatorFactory validatorFactory;

	private ChatModel model;

	private VacancyParser parser;

	@BeforeAll
	static void createValidatorFactory() {
		validatorFactory = Validation.buildDefaultValidatorFactory();
	}

	@AfterAll
	static void closeValidatorFactory() {
		validatorFactory.close();
	}

	@BeforeEach
	void createParser() {
		model = mockChatModel();
		parser = new VacancyParser(ChatClient.builder(model), TestPrompts.load(), validatorFactory.getValidator());
	}

	@Test
	void returnsValidFirstAnswerWithoutRetry() {
		when(model.call(any(Prompt.class))).thenReturn(text(VALID));

		Vacancy vacancy = parser.parse(VACANCY_TEXT);

		assertThat(vacancy.title()).isEqualTo("Senior Java Engineer");
		assertThat(vacancy.workFormat()).isEqualTo(WorkFormat.REMOTE);
		assertThat(vacancy.requiredSkills()).containsExactly("Java");
		verify(model, times(1)).call(any(Prompt.class));
	}

	@Test
	void retriesInvalidAnswerWithItsViolations() {
		when(model.call(any(Prompt.class))).thenReturn(text(BLANK_TITLE), text(VALID));

		Vacancy vacancy = parser.parse(VACANCY_TEXT);

		assertThat(vacancy.title()).isEqualTo("Senior Java Engineer");
		List<Message> retry = prompts().get(1).getInstructions();
		assertThat(retry).extracting(Message::getMessageType)
			.containsExactly(MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.USER);
		assertThat(retry.get(1).getText()).contains(VACANCY_TEXT);
		assertThat(retry.get(2).getText()).isEqualTo(BLANK_TITLE);
		assertThat(retry.get(3).getText()).contains("title: must not be blank");
	}

	@Test
	void throwsWhenAnswerIsInvalidTwice() {
		when(model.call(any(Prompt.class))).thenReturn(text(BLANK_TITLE), text(BLANK_TITLE));

		assertThatExceptionOfType(VacancyParsingException.class).isThrownBy(() -> parser.parse(VACANCY_TEXT))
			.satisfies(ex -> assertThat(ex.getErrors()).containsExactly("title: must not be blank"));
		verify(model, times(2)).call(any(Prompt.class));
	}

	@Test
	void retriesMalformedJsonAsValidationFailure() {
		when(model.call(any(Prompt.class))).thenReturn(text("{\"title\": \"Senior Java"), text(VALID));

		Vacancy vacancy = parser.parse(VACANCY_TEXT);

		assertThat(vacancy.company()).isEqualTo("Acme");
		assertThat(prompts().get(1).getInstructions().getLast().getText())
			.contains("(response): could not be read as the requested JSON object");
	}

	/**
	 * The schema must reach the model as the request's output schema, not as text in the prompt. Spring AI's Anthropic
	 * options drop the {@code $schema} keyword when they take the schema; nothing else changes.
	 */
	@Test
	void sendsVacancySchemaAsNativeStructuredOutputOnEveryAttempt() {
		when(model.call(any(Prompt.class))).thenReturn(text(BLANK_TITLE), text(VALID));
		JsonMapper json = JsonMapper.shared();
		ObjectNode expectedSchema = (ObjectNode) json.readTree(new RawAnswerConverter<>(Vacancy.class).getJsonSchema());
		expectedSchema.remove("$schema");

		parser.parse(VACANCY_TEXT);

		assertThat(prompts()).allSatisfy(prompt -> {
			assertThat(prompt.getOptions()).isInstanceOfSatisfying(StructuredOutputChatOptions.class,
					options -> assertThat(json.readTree(options.getOutputSchema()))
						.isEqualTo(expectedSchema));
			assertThat(prompt.getInstructions()).extracting(Message::getText)
				.noneSatisfy(text -> assertThat(text).contains("$schema"));
		});
	}

	private List<Prompt> prompts() {
		ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
		verify(model, times(2)).call(captor.capture());
		return captor.getAllValues();
	}
}
