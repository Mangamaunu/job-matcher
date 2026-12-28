package com.jobmatcher.prompt;

import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Prompt texts, rendered from the StringTemplate files in {@code classpath:prompts/}. Every template is loaded when the
 * bean is created, so a missing or unreadable file stops the application at startup.
 */
@Component
public class Prompts {

	private final PromptTemplate vacancyParseSystem;

	private final PromptTemplate vacancyParseUser;

	private final PromptTemplate validationFix;

	private final PromptTemplate matchSystem;

	private final PromptTemplate matchUser;

	public Prompts(@Value("classpath:prompts/vacancy-parse-system.st") Resource vacancyParseSystem,
			@Value("classpath:prompts/vacancy-parse-user.st") Resource vacancyParseUser,
			@Value("classpath:prompts/validation-fix.st") Resource validationFix,
			@Value("classpath:prompts/match-system.st") Resource matchSystem,
			@Value("classpath:prompts/match-user.st") Resource matchUser) {
		this.vacancyParseSystem = load(vacancyParseSystem);
		this.vacancyParseUser = load(vacancyParseUser);
		this.validationFix = load(validationFix);
		this.matchSystem = load(matchSystem);
		this.matchUser = load(matchUser);
	}

	public String vacancyParseSystem() {
		return vacancyParseSystem.render();
	}

	public String vacancyParseUser(String vacancyText) {
		return vacancyParseUser.render(Map.of("vacancyText", vacancyText));
	}

	/**
	 * Renders the request to fix a response that failed validation.
	 *
	 * @param errors one entry per failed check, each written as {@code path: message}
	 */
	public String validationFix(List<String> errors) {
		return validationFix.render(Map.of("errors", String.join("\n", errors)));
	}

	public String matchSystem() {
		return matchSystem.render();
	}

	/**
	 * Renders the match request.
	 *
	 * @param vacancyText the vacancy as the user sent it
	 * @param vacancyJson the parsed vacancy as JSON
	 * @param profileJson the candidate profile as JSON
	 */
	public String matchUser(String vacancyText, String vacancyJson, String profileJson) {
		return matchUser.render(
				Map.of("vacancyText", vacancyText, "vacancyJson", vacancyJson, "profileJson", profileJson));
	}

	private static PromptTemplate load(Resource resource) {
		if (!resource.isReadable()) {
			throw new IllegalStateException("Prompt template not found or not readable: " + resource.getDescription());
		}
		return new PromptTemplate(resource);
	}
}
