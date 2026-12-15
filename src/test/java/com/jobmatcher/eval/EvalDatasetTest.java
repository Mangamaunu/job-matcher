package com.jobmatcher.eval;

import com.jobmatcher.vacancy.Vacancy;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Guards the eval dataset: every posting has a readable, valid label and the expected file layout. */
class EvalDatasetTest {

	private static final YAMLMapper YAML_MAPPER = YAMLMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	private static final PathMatchingResourcePatternResolver RESOLVER = new PathMatchingResourcePatternResolver();

	private static ValidatorFactory validatorFactory;

	@BeforeAll
	static void createValidatorFactory() {
		validatorFactory = Validation.buildDefaultValidatorFactory();
	}

	@AfterAll
	static void closeValidatorFactory() {
		validatorFactory.close();
	}

	@Test
	void hasFifteenVacanciesEachWithALabel() throws IOException {
		assertThat(names("vacancies", ".txt")).hasSize(15).isEqualTo(names("expected", ".yaml"));
	}

	@ParameterizedTest
	@MethodSource("vacancyNames")
	void vacancyStartsWithSourceLineThenPostingText(String name) throws IOException {
		String text = read("eval/vacancies/" + name + ".txt");

		assertThat(text.lines().findFirst().orElse(""))
			.matches("# source: https://\\S+ \\| retrieved: \\d{4}-\\d{2}-\\d{2}");
		assertThat(text.lines().skip(1).filter(line -> !line.isBlank()).count()).isGreaterThan(10);
	}

	@ParameterizedTest
	@MethodSource("vacancyNames")
	void labelIsAValidVacancy(String name) throws IOException {
		Vacancy label = YAML_MAPPER.readValue(read("eval/expected/" + name + ".yaml"), Vacancy.class);

		assertThat(validatorFactory.getValidator().validate(label)).isEmpty();
		List<String> niceToHave = lowerCase(label.niceToHaveSkills());
		assertThat(lowerCase(label.requiredSkills())).doesNotHaveDuplicates().filteredOn(niceToHave::contains).isEmpty();
		assertThat(niceToHave).doesNotHaveDuplicates();
	}

	static Stream<String> vacancyNames() throws IOException {
		return names("vacancies", ".txt").stream();
	}

	private static List<String> names(String folder, String extension) throws IOException {
		Resource[] files = RESOLVER.getResources("classpath:eval/" + folder + "/*" + extension);
		return Arrays.stream(files)
			.map(Resource::getFilename)
			.map(filename -> filename.substring(0, filename.length() - extension.length()))
			.sorted()
			.toList();
	}

	private static String read(String path) throws IOException {
		try (InputStream in = RESOLVER.getResource("classpath:" + path).getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static List<String> lowerCase(List<String> skills) {
		return skills.stream().map(skill -> skill.toLowerCase(Locale.ROOT)).toList();
	}
}
