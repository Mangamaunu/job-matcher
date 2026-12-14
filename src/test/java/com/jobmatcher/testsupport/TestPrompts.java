package com.jobmatcher.testsupport;

import com.jobmatcher.prompt.Prompts;
import org.springframework.core.io.ClassPathResource;

/** Loads the real prompt templates from {@code prompts/} for tests that run without a Spring context. */
public final class TestPrompts {

	private TestPrompts() {
	}

	public static Prompts load() {
		return new Prompts(template("vacancy-parse-system"), template("vacancy-parse-user"), template("validation-fix"),
				template("match-system"), template("match-user"));
	}

	private static ClassPathResource template(String name) {
		return new ClassPathResource("prompts/" + name + ".st");
	}
}
