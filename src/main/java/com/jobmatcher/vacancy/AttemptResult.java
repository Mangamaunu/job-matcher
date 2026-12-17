package com.jobmatcher.vacancy;

/** How one answer of the model to a parse request turned out. */
public enum AttemptResult {

	/** A {@link Vacancy} that passes Bean Validation. */
	VALID,

	/** The answer can't be read as a {@link Vacancy}, e.g. broken JSON or text around it. */
	UNREADABLE,

	/** The answer reads as a {@link Vacancy} but fails Bean Validation. */
	INVALID
}
