package com.jobmatcher.eval;

import com.jobmatcher.vacancy.Vacancy;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** The eval dataset in {@code src/test/resources/eval}: each posting's text with its label. See the README there. */
public final class EvalDataset {

	private static final YAMLMapper YAML_MAPPER = YAMLMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	private static final PathMatchingResourcePatternResolver RESOLVER = new PathMatchingResourcePatternResolver();

	private EvalDataset() {
	}

	/** All cases, ordered by name. */
	public static List<EvalCase> load() {
		try {
			return Arrays.stream(RESOLVER.getResources("classpath:eval/vacancies/*.txt"))
				.map(EvalDataset::load)
				.sorted(Comparator.comparing(EvalCase::name))
				.toList();
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not list the eval vacancies", ex);
		}
	}

	private static EvalCase load(Resource vacancyFile) {
		String filename = Objects.requireNonNull(vacancyFile.getFilename());
		String name = filename.substring(0, filename.length() - ".txt".length());
		String text = postingText(read(vacancyFile));
		Vacancy expected = YAML_MAPPER.readValue(read(RESOLVER.getResource("classpath:eval/expected/" + name + ".yaml")),
				Vacancy.class);
		return new EvalCase(name, text, expected);
	}

	/** The file without its first line, the source comment, and the blank lines after it. */
	static String postingText(String file) {
		if (!file.startsWith("# source:")) {
			throw new IllegalArgumentException("A vacancy file must start with its '# source:' line");
		}
		int lineEnd = file.indexOf('\n');
		return lineEnd < 0 ? "" : file.substring(lineEnd + 1).strip();
	}

	private static String read(Resource resource) {
		try (InputStream in = resource.getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not read " + resource.getDescription(), ex);
		}
	}

	/**
	 * One posting of the dataset.
	 *
	 * @param name the file name without extension, e.g. {@code 02-space-inch}
	 * @param text the posting text as the parser gets it, without the source line
	 * @param expected the label
	 */
	public record EvalCase(String name, String text, Vacancy expected) {
	}
}
