package com.jobmatcher.web;

import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.jobmatcher.llm.NoModelAnswerException;
import com.jobmatcher.llm.RequestTimeoutException;
import com.jobmatcher.match.MatchValidationException;
import com.jobmatcher.vacancy.VacancyParsingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns errors into {@link ProblemDetail} responses: 400 for an invalid request (via
 * {@link ResponseEntityExceptionHandler}), 422 when the model's parse or match can't be made valid, 502 when the
 * language model provider fails or returns nothing, 504 when the request takes longer than its deadline. Validation
 * errors are listed in an {@code errors} property as {@code path: message} lines.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		ex.getBody()
			.setProperty("errors", ex.getBindingResult()
				.getFieldErrors()
				.stream()
				.map(error -> error.getField() + ": " + error.getDefaultMessage())
				.sorted()
				.toList());
		return super.handleMethodArgumentNotValid(ex, headers, status, request);
	}

	@ExceptionHandler(VacancyParsingException.class)
	ProblemDetail handleVacancyParsing(VacancyParsingException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"The model's answer was still invalid after one correction attempt.");
		problem.setTitle("Vacancy could not be parsed");
		problem.setProperty("errors", ex.getErrors());
		return problem;
	}

	@ExceptionHandler(MatchValidationException.class)
	ProblemDetail handleMatchValidation(MatchValidationException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
				"The model's answer was still invalid after one correction attempt.");
		problem.setTitle("Vacancy could not be matched");
		problem.setProperty("errors", ex.getErrors());
		return problem;
	}

	/** Also matches an {@link AnthropicException} wrapped in another exception. */
	@ExceptionHandler(AnthropicException.class)
	ProblemDetail handleProviderError(AnthropicException ex) {
		log.error("Language model provider call failed", ex);
		ProblemDetail problem = badGateway("The language model provider failed to answer.");
		if (ex instanceof AnthropicServiceException serviceException) {
			problem.setProperty("providerStatus", serviceException.statusCode());
		}
		return problem;
	}

	@ExceptionHandler(NoModelAnswerException.class)
	ProblemDetail handleNoAnswer(NoModelAnswerException ex) {
		log.error("Language model returned no answer", ex);
		return badGateway("The language model returned no answer.");
	}

	private static ProblemDetail badGateway(String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, detail);
		problem.setTitle("Language model provider error");
		return problem;
	}

	@ExceptionHandler(RequestTimeoutException.class)
	ProblemDetail handleTimeout(RequestTimeoutException ex) {
		log.error("Request to the language model timed out", ex);
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.GATEWAY_TIMEOUT,
				"The language model didn't answer within " + ex.getTimeout().toSeconds() + " s.");
		problem.setTitle("Language model timeout");
		return problem;
	}
}
