package com.jobmatcher.tools;

import com.jobmatcher.profile.CandidateProfile;
import com.jobmatcher.profile.CandidateProfileRepository;
import com.jobmatcher.vacancy.Grade;
import com.jobmatcher.vacancy.SalaryPeriod;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.VacancyParser;
import com.jobmatcher.vacancy.VacancyParsingException;
import com.jobmatcher.vacancy.WorkFormat;
import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VacancyToolsTest {

	private static final String VACANCY_TEXT = "Senior AI Engineer at Acme {remote}\n\"Python\" required";

	private final CandidateProfileRepository repository = mock(CandidateProfileRepository.class);

	private final VacancyParser parser = mock(VacancyParser.class);

	private final VacancyTools tools = new VacancyTools(repository, parser);

	@Test
	void getCandidateProfileReturnsProfileFromRepository() {
		CandidateProfile profile = profile();
		when(repository.get()).thenReturn(profile);

		assertThat(tools.getCandidateProfile()).isSameAs(profile);
		verifyNoInteractions(parser);
	}

	@Test
	void parseVacancyPassesTextUnchangedToParser() {
		Vacancy vacancy = vacancy();
		when(parser.parse(VACANCY_TEXT)).thenReturn(vacancy);

		assertThat(tools.parseVacancy(VACANCY_TEXT)).isSameAs(vacancy);
		verify(parser).parse(VACANCY_TEXT);
		verifyNoInteractions(repository);
	}

	@Test
	void parseVacancyPropagatesParsingFailure() {
		VacancyParsingException failure = new VacancyParsingException(List.of("title: must not be blank"));
		when(parser.parse(VACANCY_TEXT)).thenThrow(failure);

		assertThatThrownBy(() -> tools.parseVacancy(VACANCY_TEXT)).isSameAs(failure);
	}

	@Test
	void registersBothToolsWithDescriptions() {
		assertThat(Arrays.stream(ToolCallbacks.from(tools)).map(callback -> callback.getToolDefinition().name()))
			.containsExactlyInAnyOrder("getCandidateProfile", "parseVacancy");
		assertThat(ToolCallbacks.from(tools))
			.allSatisfy(callback -> assertThat(callback.getToolDefinition().description()).isNotBlank());
	}

	@Test
	void parseVacancyToolRequiresTextArgument() {
		assertThat(callback("parseVacancy").getToolDefinition().inputSchema()).contains("\"text\"")
			.containsPattern("\"required\"\\s*:\\s*\\[\\s*\"text\"\\s*]");
	}

	@Test
	void parseVacancyToolCallDeliversJsonArgumentAndReturnsJson() {
		when(parser.parse(VACANCY_TEXT)).thenReturn(vacancy());

		String result = callback("parseVacancy").call("{\"text\":\"Senior AI Engineer at Acme {remote}\\n\\\"Python\\\" required\"}");

		verify(parser).parse(VACANCY_TEXT);
		assertThat(result).contains("\"title\":\"Senior AI Engineer\"", "\"workFormat\":\"REMOTE\"", "\"grade\":null");
	}

	@Test
	void getCandidateProfileToolCallReturnsJson() {
		when(repository.get()).thenReturn(profile());

		String result = callback("getCandidateProfile").call("{}");

		assertThat(result).contains("\"targetGrade\":\"SENIOR\"", "\"skills\":[\"Java\",\"Python\"]",
				"\"minSalary\":{\"amount\":100000,\"currency\":\"EUR\",\"period\":\"YEAR\"}");
	}

	private ToolCallback callback(String name) {
		return Arrays.stream(ToolCallbacks.from(tools))
			.filter(callback -> callback.getToolDefinition().name().equals(name))
			.findFirst()
			.orElseThrow();
	}

	private static CandidateProfile profile() {
		return new CandidateProfile("Jane Doe", "Backend engineer", "Barcelona, Spain", 8, Grade.SENIOR,
				List.of("Java", "Python"), List.of(new CandidateProfile.Language("English", "C1")),
				List.of(new CandidateProfile.Experience("Acme", "Engineer", "2020 - Present", List.of("Built APIs"))),
				List.of(new CandidateProfile.Education("UPC", "MSc Computer Science", null)),
				new CandidateProfile.Preferences(List.of(WorkFormat.REMOTE), true,
						new CandidateProfile.MinSalary(new BigDecimal("100000"), "EUR", SalaryPeriod.YEAR)));
	}

	private static Vacancy vacancy() {
		return new Vacancy("Senior AI Engineer", "Acme", null, WorkFormat.REMOTE, null, null, List.of("Python"),
				List.of(), List.of(), null);
	}
}
