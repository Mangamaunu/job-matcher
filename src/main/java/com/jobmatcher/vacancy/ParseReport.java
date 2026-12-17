package com.jobmatcher.vacancy;

import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * What happened when the parser asked the model for a {@link Vacancy}.
 *
 * @param vacancy the valid answer, or {@code null} if the corrected answer still has errors
 * @param attempts one entry per model call, in order: one if the first answer was valid, otherwise two
 */
public record ParseReport(@Nullable Vacancy vacancy, List<Attempt> attempts) {

	public ParseReport {
		attempts = List.copyOf(attempts);
	}
}
