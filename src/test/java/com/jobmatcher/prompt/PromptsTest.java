package com.jobmatcher.prompt;

import com.jobmatcher.testsupport.TestPrompts;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class PromptsTest {

	/** Contains the template engine's delimiters and other characters a template must not interpret. */
	private static final String VACANCY_TEXT = """
			Java Engineer {remote} <b>Berlin</b> $salary$ \\n "quoted" 50% {{x}}""";

	private final Prompts prompts = TestPrompts.load();

	@Test
	void systemPromptsRenderWithoutVariables() {
		assertThat(prompts.vacancyParseSystem()).isNotBlank().contains("# title");
		assertThat(prompts.matchSystem()).isNotBlank().contains("parsed_vacancy").doesNotContain("parseVacancy");
	}

	@Test
	void userPromptsPutVacancyTextVerbatimInsideVacancyTags() {
		assertThat(prompts.vacancyParseUser(VACANCY_TEXT)).contains("<vacancy>\n" + VACANCY_TEXT + "\n</vacancy>")
			.doesNotContain("{vacancyText}");
		assertThat(prompts.matchUser(VACANCY_TEXT, "{}", "{}")).contains("<vacancy>\n" + VACANCY_TEXT + "\n</vacancy>")
			.doesNotContain("{vacancyText}");
	}

	@Test
	void matchUserPromptPutsProfileAndParsedVacancyInTheirTags() {
		String rendered = prompts.matchUser(VACANCY_TEXT, "{\"title\":\"Java Engineer\"}", "{\"headline\":\"Dev\"}");

		assertThat(rendered).contains("<parsed_vacancy>\n{\"title\":\"Java Engineer\"}\n</parsed_vacancy>")
			.contains("<candidate_profile>\n{\"headline\":\"Dev\"}\n</candidate_profile>")
			.doesNotContain("{vacancyJson}", "{profileJson}");
	}

	@Test
	void validationFixListsOneErrorPerLine() {
		String rendered = prompts.validationFix(List.of("title: must not be blank", "salary.max: must be >= min"));

		assertThat(rendered).contains("title: must not be blank\nsalary.max: must be >= min")
			.doesNotContain("{errors}");
	}

	@Test
	void failsFastWhenTemplateIsMissing() {
		ClassPathResource existing = new ClassPathResource("prompts/match-user.st");

		assertThatIllegalStateException()
			.isThrownBy(() -> new Prompts(existing, existing, new ClassPathResource("prompts/missing.st"), existing,
					existing))
			.withMessageContaining("missing.st");
	}
}
