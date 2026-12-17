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
import static org.assertj.core.api.Assertions.tuple;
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

	/** Cut off in the middle, so it can't be read as JSON. */
	private static final String MALFORMED = "{\"title\": \"Senior Java";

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
		parser = parser(StructuredOutputMode.NATIVE, TestPrompts.load().vacancyParseSystem());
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
		when(model.call(any(Prompt.class))).thenReturn(text(MALFORMED), text(VALID));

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

	/**
	 * Without native structured output the schema reaches the model only as text: Spring AI appends the converter's
	 * format instructions to the last user message, on the retry too, and the request carries no output schema.
	 */
	@Test
	void sendsSchemaAsInstructionsInPromptMode() {
		parser = parser(StructuredOutputMode.PROMPT, TestPrompts.load().vacancyParseSystem());
		when(model.call(any(Prompt.class))).thenReturn(text(BLANK_TITLE), text(VALID));
		String format = new RawAnswerConverter<>(Vacancy.class).getFormat();

		parser.parse(VACANCY_TEXT);

		assertThat(prompts()).allSatisfy(prompt -> {
			assertThat(prompt.getOptions()).isInstanceOfSatisfying(StructuredOutputChatOptions.class,
					options -> assertThat(options.getOutputSchema()).isNull());
			assertThat(prompt.getInstructions().getLast().getText()).contains(format.strip());
		});
	}

	@Test
	void sendsGivenSystemPromptOnEveryAttempt() {
		parser = parser(StructuredOutputMode.NATIVE, "Custom system prompt.");
		when(model.call(any(Prompt.class))).thenReturn(text(BLANK_TITLE), text(VALID));

		parser.parse(VACANCY_TEXT);

		assertThat(prompts()).allSatisfy(prompt -> assertThat(prompt.getSystemMessage().getText())
			.isEqualTo("Custom system prompt."));
	}

	@Test
	void reportsSingleValidAttempt() {
		when(model.call(any(Prompt.class))).thenReturn(text(VALID));

		ParseReport report = parser.parseWithReport(VACANCY_TEXT);

		assertThat(report.vacancy()).isNotNull();
		assertThat(report.attempts()).containsExactly(new Attempt(1, AttemptResult.VALID, List.of()));
	}

	@Test
	void reportsUnreadableAnswerFixedOnSecondAttempt() {
		when(model.call(any(Prompt.class))).thenReturn(text(MALFORMED), text(VALID));

		ParseReport report = parser.parseWithReport(VACANCY_TEXT);

		assertThat(report.vacancy()).isNotNull();
		assertThat(report.attempts()).extracting(Attempt::number, Attempt::result)
			.containsExactly(tuple(1, AttemptResult.UNREADABLE), tuple(2, AttemptResult.VALID));
		assertThat(report.attempts().getFirst().errors()).singleElement()
			.asString()
			.startsWith("(response): could not be read as the requested JSON object");
		assertThat(report.attempts().getLast().errors()).isEmpty();
	}

	@Test
	void reportsUnreadableAnswerTwiceWithoutVacancy() {
		when(model.call(any(Prompt.class))).thenReturn(text(MALFORMED), text(MALFORMED));

		ParseReport report = parser.parseWithReport(VACANCY_TEXT);

		assertThat(report.vacancy()).isNull();
		assertThat(report.attempts()).extracting(Attempt::result)
			.containsExactly(AttemptResult.UNREADABLE, AttemptResult.UNREADABLE);
	}

	@Test
	void reportsInvalidAnswerTwiceWithoutVacancy() {
		when(model.call(any(Prompt.class))).thenReturn(text(BLANK_TITLE), text(BLANK_TITLE));

		ParseReport report = parser.parseWithReport(VACANCY_TEXT);

		assertThat(report.vacancy()).isNull();
		assertThat(report.attempts()).containsExactly(
				new Attempt(1, AttemptResult.INVALID, List.of("title: must not be blank")),
				new Attempt(2, AttemptResult.INVALID, List.of("title: must not be blank")));
	}

	private VacancyParser parser(StructuredOutputMode mode, String systemPrompt) {
		return new VacancyParser(ChatClient.builder(model), TestPrompts.load(), validatorFactory.getValidator(), mode,
				systemPrompt);
	}

	private List<Prompt> prompts() {
		ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
		verify(model, times(2)).call(captor.capture());
		return captor.getAllValues();
	}
}
