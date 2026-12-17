package com.jobmatcher.experiment;

import com.jobmatcher.prompt.Prompts;
import com.jobmatcher.vacancy.StructuredOutputMode;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * One parser configuration that the experiments compare. Each differs from {@code baseline} in one thing: how the
 * schema reaches the model ({@code prompt}), worked examples in the system prompt ({@code few-shot}) or the rules
 * against inventing values left out of it ({@code no-rule}).
 *
 * @param name the name used in {@code -Dexperiment.variants} and in the results
 * @param mode how the schema reaches the model
 * @param systemPrompt the rendered system prompt
 */
public record Variant(String name, StructuredOutputMode mode, String systemPrompt) {

	/**
	 * The variant of that name. The prompt variant files are read as plain text: the few-shot examples contain JSON,
	 * which isn't a valid template, and {@code PromptVariantsTest} checks that the base prompt reads the same either
	 * way.
	 *
	 * @param name one of {@link ExperimentSettings#VARIANTS}
	 * @throws IllegalArgumentException if no variant has that name
	 */
	public static Variant named(String name, Prompts prompts) {
		return switch (name) {
			case "baseline" -> new Variant(name, StructuredOutputMode.NATIVE, prompts.vacancyParseSystem());
			case "prompt" -> new Variant(name, StructuredOutputMode.PROMPT, prompts.vacancyParseSystem());
			case "few-shot" -> new Variant(name, StructuredOutputMode.NATIVE,
					plainText("prompts/vacancy-parse-system-few-shot.st"));
			case "no-rule" -> new Variant(name, StructuredOutputMode.NATIVE,
					plainText("prompts/vacancy-parse-system-no-invent-rule.st"));
			default -> throw new IllegalArgumentException(
					"No variant named '" + name + "'; choose from " + ExperimentSettings.VARIANTS);
		};
	}

	private static String plainText(String path) {
		try {
			return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not read the prompt variant " + path, ex);
		}
	}
}
