package com.jobmatcher.vacancy;

import java.util.List;

/** Thrown when the model's answer is still not a valid {@link Vacancy} after the one correction attempt. */
public class VacancyParsingException extends RuntimeException {

	/** What is wrong with the last answer, one {@code path: message} line per error. */
	private final List<String> errors;

	public VacancyParsingException(List<String> errors) {
		super("Vacancy still invalid after one retry: " + String.join("; ", errors));
		this.errors = List.copyOf(errors);
	}

	public List<String> getErrors() {
		return errors;
	}
}
