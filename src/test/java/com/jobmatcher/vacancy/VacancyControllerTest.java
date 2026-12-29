package com.jobmatcher.vacancy;

import com.anthropic.core.JsonValue;
import com.anthropic.core.http.Headers;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.RateLimitException;
import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.llm.RequestDeadline;
import com.jobmatcher.llm.RequestTimeoutException;
import com.jobmatcher.match.Evidence;
import com.jobmatcher.match.MatchResult;
import com.jobmatcher.match.MatchService;
import com.jobmatcher.match.MatchValidationException;
import com.jobmatcher.match.Recommendation;
import com.jobmatcher.web.ApiExceptionHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@WebMvcTest(VacancyController.class)
@Import({ ApiExceptionHandler.class, RequestDeadline.class })
class VacancyControllerTest {

	private static final String TEXT = "Senior Java Engineer at Acme. Fully remote.";

	@Autowired
	private MockMvcTester mvc;

	@MockitoBean
	private VacancyParser vacancyParser;

	@MockitoBean
	private MatchService matchService;

	@Test
	void parseReturnsVacancy() {
		when(vacancyParser.parse(TEXT)).thenReturn(new Vacancy("Senior Java Engineer", "Acme", null, WorkFormat.REMOTE,
				Grade.SENIOR, null, List.of("Java"), List.of(), List.of(), null));

		MvcTestResult result = post("/api/vacancies/parse", body(TEXT));

		assertThat(result).hasStatusOk().hasContentType(MediaType.APPLICATION_JSON);
		assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Senior Java Engineer");
		assertThat(result).bodyJson().extractingPath("$.workFormat").isEqualTo("REMOTE");
		assertThat(result).bodyJson().extractingPath("$.requiredSkills").asArray().containsExactly("Java");
	}

	@Test
	void matchReturnsMatchResult() {
		when(matchService.match(TEXT)).thenReturn(new MatchResult(72, List.of(new Evidence("Java", "Java Engineer")),
				List.of(), List.of(), Recommendation.APPLY, new Evidence("Good fit", "Fully remote")));

		MvcTestResult result = post("/api/vacancies/match", body(TEXT));

		assertThat(result).hasStatusOk().hasContentType(MediaType.APPLICATION_JSON);
		assertThat(result).bodyJson().extractingPath("$.score").isEqualTo(72);
		assertThat(result).bodyJson().extractingPath("$.recommendation").isEqualTo("APPLY");
		assertThat(result).bodyJson().extractingPath("$.matchedSkills[0].quote").isEqualTo("Java Engineer");
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/vacancies/parse", "/api/vacancies/match" })
	void rejectsBlankText(String uri) {
		MvcTestResult result = post(uri, body("   "));

		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.errors").asArray().containsExactly("text: must not be blank");
		verifyNoInteractions(vacancyParser, matchService);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/vacancies/parse", "/api/vacancies/match" })
	void rejectsTooLongText(String uri) {
		MvcTestResult result = post(uri, body("x".repeat(50_001)));

		assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(result).bodyJson().extractingPath("$.errors").asArray()
			.containsExactly("text: size must be between 0 and 50000");
		verifyNoInteractions(vacancyParser, matchService);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/vacancies/parse", "/api/vacancies/match" })
	void rejectsMissingOrMalformedBody(String uri) {
		assertThat(post(uri, "{}")).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(post(uri, "{\"text\": ")).hasStatus(HttpStatus.BAD_REQUEST)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(post(uri, "")).hasStatus(HttpStatus.BAD_REQUEST);
		verifyNoInteractions(vacancyParser, matchService);
	}

	@Test
	void parseReturns422WhenVacancyStaysInvalid() {
		when(vacancyParser.parse(anyString()))
			.thenThrow(new VacancyParsingException(List.of("title: must not be blank", "workFormat: must not be null")));

		MvcTestResult result = post("/api/vacancies/parse", body(TEXT));

		assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Vacancy could not be parsed");
		assertThat(result).bodyJson().extractingPath("$.errors").asArray()
			.containsExactly("title: must not be blank", "workFormat: must not be null");
	}

	@Test
	void matchReturns422WhenMatchStaysInvalid() {
		when(matchService.match(anyString())).thenThrow(new MatchValidationException(
				List.of("gaps[0].quote: not found in the vacancy text; copy the passage exactly")));

		MvcTestResult result = post("/api/vacancies/match", body(TEXT));

		assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
			.hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Vacancy could not be matched");
		assertThat(result).bodyJson().extractingPath("$.errors").asArray()
			.containsExactly("gaps[0].quote: not found in the vacancy text; copy the passage exactly");
	}

	@Test
	void returns502WhenModelGivesNoAnswer() {
		when(matchService.match(anyString())).thenThrow(new NoModelAnswerException("The model returned no answer on attempt 1"));

		MvcTestResult result = post("/api/vacancies/match", body(TEXT));

		assertThat(result).hasStatus(HttpStatus.BAD_GATEWAY);
		assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("The language model returned no answer.");
	}

	@Test
	void returns502WithProviderStatusWhenProviderRejectsCall() {
		when(vacancyParser.parse(anyString())).thenThrow(RateLimitException.builder()
			.headers(Headers.builder().build())
			.body(JsonValue.from(Map.of()))
			.build());

		MvcTestResult result = post("/api/vacancies/parse", body(TEXT));

		assertThat(result).hasStatus(HttpStatus.BAD_GATEWAY);
		assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Language model provider error");
		assertThat(result).bodyJson().extractingPath("$.providerStatus").isEqualTo(429);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/vacancies/parse", "/api/vacancies/match" })
	void returns504WhenTheRequestTakesLongerThanItsDeadline(String uri) {
		when(vacancyParser.parse(anyString())).thenThrow(new RequestTimeoutException(Duration.ofSeconds(60)));
		when(matchService.match(anyString())).thenThrow(new RequestTimeoutException(Duration.ofSeconds(60)));

		MvcTestResult result = post(uri, body(TEXT));

		assertThat(result).hasStatus(HttpStatus.GATEWAY_TIMEOUT);
		assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Language model timeout");
		assertThat(result).bodyJson().extractingPath("$.detail")
			.isEqualTo("The language model didn't answer within 60 s.");
	}

	@Test
	void parsesOnAVirtualThread() {
		when(vacancyParser.parse(TEXT)).thenAnswer(invocation -> {
			assertThat(Thread.currentThread().isVirtual()).isTrue();
			return new Vacancy("Senior Java Engineer", "Acme", null, WorkFormat.REMOTE, null, null, List.of(), List.of(),
					List.of(), null);
		});

		assertThat(post("/api/vacancies/parse", body(TEXT))).hasStatusOk();
	}

	@Test
	void matchesOnAVirtualThread() {
		when(matchService.match(TEXT)).thenAnswer(invocation -> {
			assertThat(Thread.currentThread().isVirtual()).isTrue();
			return new MatchResult(50, List.of(), List.of(), List.of(), Recommendation.APPLY_WITH_CAVEATS,
					new Evidence("Some fit", "Java Engineer"));
		});

		assertThat(post("/api/vacancies/match", body(TEXT))).hasStatusOk();
	}

	/** Spring AI may wrap the SDK's exception; the handler must still recognise it. */
	@Test
	void returns502WhenProviderErrorIsWrapped() {
		when(matchService.match(anyString()))
			.thenThrow(new IllegalStateException("call failed", new AnthropicIoException("connection reset")));

		MvcTestResult result = post("/api/vacancies/match", body(TEXT));

		assertThat(result).hasStatus(HttpStatus.BAD_GATEWAY);
		assertThat(result).bodyJson().extractingPath("$.detail")
			.isEqualTo("The language model provider failed to answer.");
	}

	private MvcTestResult post(String uri, String content) {
		return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(content).exchange();
	}

	private static String body(String text) {
		return "{\"text\":\"" + text + "\"}";
	}
}
