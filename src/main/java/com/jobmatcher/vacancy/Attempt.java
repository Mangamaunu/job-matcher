package com.jobmatcher.vacancy;

import java.util.List;

/**
 * One model call of a parse and how its answer turned out.
 *
 * @param number 1 for the first answer, 2 for the corrected one
 * @param result how the answer turned out
 * @param errors {@code path: message} lines; empty for a valid answer
 */
public record Attempt(int number, AttemptResult result, List<String> errors) {

	public Attempt {
		errors = List.copyOf(errors);
	}
}
