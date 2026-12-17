package com.jobmatcher.experiment;

import java.util.Arrays;
import java.util.List;

/**
 * Which parser variants an experiment run compares and how many times it parses the dataset with each, read from
 * {@code -Dexperiment.variants} and {@code -Dexperiment.runs}. The defaults are the full experiment: every variant,
 * three runs.
 *
 * @param variants the variant names, in the order the runs go through them
 * @param runs how many times each variant parses every vacancy of the dataset
 */
public record ExperimentSettings(List<String> variants, int runs) {

	/** Every variant the harness knows, in the order of the plan. */
	public static final List<String> VARIANTS = List.of("baseline", "prompt", "few-shot", "no-rule");

	public static final String DEFAULT_RUNS = "3";

	public ExperimentSettings {
		variants = List.copyOf(variants);
	}

	public static ExperimentSettings fromSystemProperties() {
		return parse(System.getProperty("experiment.variants", String.join(",", VARIANTS)),
				System.getProperty("experiment.runs", DEFAULT_RUNS));
	}

	/**
	 * Reads the settings from the property values, so that a mistake stops the run before the first model call.
	 *
	 * @param variants comma-separated variant names from {@link #VARIANTS}, each at most once
	 * @param runs a whole number of at least 1
	 * @throws IllegalArgumentException if a value is empty, unknown, repeated or not a positive number
	 */
	public static ExperimentSettings parse(String variants, String runs) {
		List<String> names = Arrays.stream(variants.split(",")).map(String::strip).filter(name -> !name.isEmpty())
			.toList();
		if (names.isEmpty()) {
			throw new IllegalArgumentException("experiment.variants is empty; choose from " + VARIANTS);
		}
		List<String> unknown = names.stream().filter(name -> !VARIANTS.contains(name)).toList();
		if (!unknown.isEmpty()) {
			throw new IllegalArgumentException(
					"experiment.variants has unknown variants " + unknown + "; choose from " + VARIANTS);
		}
		if (names.stream().distinct().count() < names.size()) {
			throw new IllegalArgumentException("experiment.variants names a variant twice: " + names);
		}
		return new ExperimentSettings(names, positiveNumber(runs));
	}

	private static int positiveNumber(String runs) {
		int value;
		try {
			value = Integer.parseInt(runs.strip());
		}
		catch (NumberFormatException ex) {
			throw new IllegalArgumentException("experiment.runs is not a whole number: '" + runs + "'", ex);
		}
		if (value < 1) {
			throw new IllegalArgumentException("experiment.runs must be at least 1, was " + value);
		}
		return value;
	}
}
