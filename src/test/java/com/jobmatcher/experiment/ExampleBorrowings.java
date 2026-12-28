package com.jobmatcher.experiment;

import com.jobmatcher.eval.FieldComparator;
import com.jobmatcher.vacancy.LanguageRequirement;
import com.jobmatcher.vacancy.Vacancy;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Finds skills and languages a parse took from the worked examples of the few-shot prompt instead of from the vacancy:
 * names in the examples' labels that the parse lists although neither the vacancy's label nor its text has them. The
 * label counts because labels name skills in their own words: "LLM evaluation" for "evaluating LLM outputs" is right,
 * yet not in the text. Every variant is checked, so that the few-shot variant can be compared with the others, which
 * can only arrive at such a name by chance.
 */
public final class ExampleBorrowings {

	private static final List<String> EXAMPLE_LABELS = List.of("experiments/few-shot/a-elastic.yaml",
			"experiments/few-shot/b-preply.yaml");

	private static final YAMLMapper YAML = YAMLMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	/** What may stand between the words of a name: spaces or hyphens, so "open-source" is "Open source". */
	private static final Pattern WORD_SEPARATOR = Pattern.compile("[\\s\\-\u2010\u2011]+");

	/** The examples' skill and language names, by their normalized form. */
	private final Map<String, String> exampleNames = new LinkedHashMap<>();

	/** @param examples the labels of the worked examples */
	public ExampleBorrowings(List<Vacancy> examples) {
		examples.stream().flatMap(ExampleBorrowings::names)
			.forEach(name -> exampleNames.putIfAbsent(FieldComparator.normalizeName(name), name));
	}

	/** Reads the labels of the examples in the few-shot prompt. */
	public static ExampleBorrowings fromFewShotExamples() {
		return new ExampleBorrowings(EXAMPLE_LABELS.stream().map(ExampleBorrowings::label).toList());
	}

	/**
	 * Returns the example names the parse lists although the vacancy's label and text don't, as the examples write
	 * them, in the examples' order. Names are matched as {@link FieldComparator} matches them ("Node.js" and "NodeJS"
	 * are the same). The text contains a name if it contains the example's or the parse's spelling standing on its own,
	 * ignoring case and whether its words are separated by spaces or hyphens, and how many.
	 *
	 * @param expected the vacancy's label
	 * @param parsed the parsed vacancy, or {@code null} if the parse failed
	 * @param text the vacancy text the model read
	 */
	public List<String> in(Vacancy expected, @Nullable Vacancy parsed, String text) {
		if (parsed == null) {
			return List.of();
		}
		Set<String> labelNames = names(expected).map(FieldComparator::normalizeName).collect(Collectors.toSet());
		Map<String, List<String>> parsedNames = names(parsed)
			.collect(Collectors.groupingBy(FieldComparator::normalizeName));
		String normalizedText = normalize(text);
		return exampleNames.entrySet().stream()
			.filter(name -> parsedNames.containsKey(name.getKey()) && !labelNames.contains(name.getKey()))
			.filter(name -> Stream.concat(Stream.of(name.getValue()), parsedNames.get(name.getKey()).stream())
				.noneMatch(spelling -> contains(normalizedText, spelling)))
			.map(Map.Entry::getValue)
			.toList();
	}

	private static boolean contains(String normalizedText, String name) {
		String words = WORD_SEPARATOR.splitAsStream(normalize(name).strip()).filter(word -> !word.isEmpty())
			.map(Pattern::quote)
			.reduce((left, right) -> left + WORD_SEPARATOR.pattern() + right)
			.orElseThrow();
		return Pattern.compile("(?<![\\p{L}\\p{N}])" + words + "(?![\\p{L}\\p{N}+#])").matcher(normalizedText).find();
	}

	private static String normalize(String text) {
		return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
	}

	private static Stream<String> names(Vacancy vacancy) {
		return Stream.of(vacancy.requiredSkills().stream(), vacancy.niceToHaveSkills().stream(),
				vacancy.languages().stream().map(LanguageRequirement::language))
			.flatMap(names -> names);
	}

	private static Vacancy label(String path) {
		try {
			return YAML.readValue(new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8), Vacancy.class);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not read the example label " + path, ex);
		}
	}
}
