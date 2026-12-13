package com.jobmatcher.vacancy;

/** Thrown when the model returns no text at all, for example because a safety filter stopped it. */
public class NoModelAnswerException extends RuntimeException {

	public NoModelAnswerException(String message) {
		super(message);
	}
}
