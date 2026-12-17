package com.jobmatcher.vacancy;

/** How {@link VacancyParser} gives the model the JSON schema of a {@link Vacancy}. */
public enum StructuredOutputMode {

	/** The schema goes with the request as the provider's native structured output, which constrains the answer. */
	NATIVE,

	/** The schema goes into the user message as text, inside Spring AI's JSON format instructions. */
	PROMPT
}
