package com.jobmatcher.llm;

import java.time.Duration;

/** Thrown when a request spends longer on the language model than {@link RequestDeadline} allows. */
public class RequestTimeoutException extends RuntimeException {

	private final Duration timeout;

	public RequestTimeoutException(Duration timeout) {
		super("The request took longer than " + timeout.toSeconds() + " s");
		this.timeout = timeout;
	}

	public Duration getTimeout() {
		return timeout;
	}
}
