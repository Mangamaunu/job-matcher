package com.jobmatcher.match;

import java.util.List;

/** Thrown when the model's match is still not valid after the one correction attempt. */
public class MatchValidationException extends RuntimeException {

	/** What is wrong with the last answer, one {@code path: message} line per error. */
	private final List<String> errors;

	public MatchValidationException(List<String> errors) {
		super("Match still invalid after one retry: " + String.join("; ", errors));
		this.errors = List.copyOf(errors);
	}

	public List<String> getErrors() {
		return errors;
	}
}
