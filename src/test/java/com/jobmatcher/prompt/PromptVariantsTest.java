package com.jobmatcher.prompt;

import com.jobmatcher.eval.EvalDataset;
import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.eval.FieldComparator;
import com.jobmatcher.testsupport.TestPrompts;
import com.jobmatcher.vacancy.Vacancy;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards the system prompt variants of the parser experiments: each variant must differ
 * from {@code vacancy-parse-system.st} only in what its experiment tests, or the comparison would measure something
 * else. The few-shot variant is the base prompt followed by two worked examples whose answers match their accepted
 * labels in {@code experiments/few-shot/} and whose texts come from outside the eval dataset. The no-rule variant is
 * the base prompt without the rules against inventing a salary and guessing values in general.
 */
class PromptVariantsTest {

	private static final String BASE = "prompts/vacancy-parse-system.st";

	private static final String FEW_SHOT = "prompts/vacancy-parse-system-few-shot.st";

	private static final String NO_RULE = "prompts/vacancy-parse-system-no-invent-rule.st";

	/**
	 * What the no-rule variant leaves out of the base prompt: the general rule against guessing, and the salary rules
	 * that say to leave out an amount, a part or a period the vacancy doesn't state. The other fields keep their own
	 * "leave it out" rules.
	 */
	private static final List<String> NO_RULE_REMOVALS = List.of(
			"- Do not invent or guess. When the vacancy does not state a value, leave the field out. "
					+ "Do not fill it with a typical or likely value.\n",
			"Leave the whole salary out when the vacancy mentions no amount. ",
			" and leave out any part the vacancy doesn't state", ", only when the text states it");

	private static final String EXAMPLES = "experiments/few-shot/";

	/** The examples in the order they appear in the few-shot prompt, by their file names in {@link #EXAMPLES}. */
	private static final List<String> EXAMPLE_NAMES = List.of("a-elastic", "b-preply");

	private static final Pattern EXAMPLE = Pattern.compile(
			"<example>\n<vacancy>\n(.*?)\n</vacancy>\n<answer>\n(.*?)\n</answer>\n</example>", Pattern.DOTALL);

	/** Length of a passage that an example may not share with a dataset vacancy. */
	private static final int SHARED_PASSAGE = 200;

	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	private static final YAMLMapper YAML = YAMLMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	private static ValidatorFactory validatorFactory;

	@BeforeAll
	static void createValidatorFactory() {
		validatorFactory = Validation.buildDefaultValidatorFactory();
	}

	@AfterAll
	static void closeValidatorFactory() {
		validatorFactory.close();
	}

	/**
	 * The harness reads the variants as plain text, because the JSON in the few-shot examples isn't a valid template.
	 * That is only a fair comparison if the base prompt rendered as a template is its plain text too.
	 */
	@Test
	void basePromptRendersAsItsPlainText() {
		assertThat(TestPrompts.load().vacancyParseSystem()).isEqualTo(read(BASE));
	}

	@Test
	void fewShotPromptIsBasePromptFollowedByExamples() {
		String fewShot = read(FEW_SHOT);

		assertThat(fewShot).startsWith(read(BASE).stripTrailing() + "\n\n# Examples\n");
		assertThat(examples()).hasSameSizeAs(EXAMPLE_NAMES);
	}

	@ParameterizedTest
	@ValueSource(strings = { "a-elastic", "b-preply" })
	void exampleTextIsTheShortenedPosting(String name) {
		String text = example(name).text();

		assertThat(text).isEqualTo(read(EXAMPLES + name + "-short.txt").strip());
		String posting = read(EXAMPLES + name + ".txt");
		assertThat(sentences(text)).as("sentences not copied word for word from %s.txt", name)
			.filteredOn(sentence -> !posting.contains(sentence))
			.isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "a-elastic", "b-preply" })
	void exampleAnswerIsValidAndMatchesItsLabel(String name) {
		Vacancy answer = JSON.readValue(example(name).answer(), Vacancy.class);
		Vacancy label = YAML.readValue(read(EXAMPLES + name + ".yaml"), Vacancy.class);

		assertThat(validatorFactory.getValidator().validate(answer)).isEmpty();
		assertThat(FieldComparator.compare(label, answer).scores())
			.filteredOn(score -> !score.correct())
			.as("fields where the answer differs from %s.yaml", name)
			.isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "a-elastic", "b-preply" })
	void exampleComesFromOutsideTheDataset(String name) {
		String text = example(name).text();
		List<EvalCase> dataset = EvalDataset.load();

		assertThat(dataset).extracting(evalCase -> evalCase.expected().company())
			.filteredOn(company -> Pattern.compile("\\b" + Pattern.quote(company) + "\\b", Pattern.CASE_INSENSITIVE)
				.matcher(text)
				.find())
			.as("dataset companies named in the %s example", name)
			.isEmpty();
		String example = collapseWhitespace(text);
		assertThat(dataset).filteredOn(evalCase -> sharesPassage(example, collapseWhitespace(evalCase.text())))
			.extracting(EvalCase::name)
			.as("dataset vacancies sharing %d characters with the %s example", SHARED_PASSAGE, name)
			.isEmpty();
	}

	@Test
	void noRulePromptIsBasePromptWithoutTheRules() {
		String expected = read(BASE);
		for (String removal : NO_RULE_REMOVALS) {
			assertThat(occurrences(expected, removal)).as("occurrences in %s of: %s", BASE, removal).isOne();
			expected = expected.replace(removal, "");
		}

		assertThat(read(NO_RULE)).isEqualTo(expected);
	}

	private static int occurrences(String text, String part) {
		int count = 0;
		for (int index = text.indexOf(part); index >= 0; index = text.indexOf(part, index + 1)) {
			count++;
		}
		return count;
	}

	private static Example example(String name) {
		return examples().get(EXAMPLE_NAMES.indexOf(name));
	}

	private static List<Example> examples() {
		Matcher matcher = EXAMPLE.matcher(read(FEW_SHOT));
		List<Example> examples = new ArrayList<>();
		while (matcher.find()) {
			examples.add(new Example(matcher.group(1), matcher.group(2)));
		}
		return examples;
	}

	private static List<String> sentences(String text) {
		return text.lines()
			.map(String::strip)
			.filter(line -> !line.isEmpty())
			.flatMap(line -> Arrays.stream(line.split("(?<=[.!?:])\\s+")))
			.toList();
	}

	private static boolean sharesPassage(String example, String vacancy) {
		for (int start = 0; start + SHARED_PASSAGE <= example.length(); start++) {
			if (vacancy.contains(example.substring(start, start + SHARED_PASSAGE))) {
				return true;
			}
		}
		return false;
	}

	private static String collapseWhitespace(String text) {
		return text.replaceAll("\\s+", " ");
	}

	private static String read(String path) {
		try {
			return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Could not read " + path, ex);
		}
	}

	/**
	 * One worked example of the few-shot prompt.
	 *
	 * @param text the vacancy text inside {@code <vacancy>}
	 * @param answer the JSON answer inside {@code <answer>}
	 */
	private record Example(String text, String answer) {
	}
}
