package com.jobmatcher.tools;

import com.jobmatcher.profile.CandidateProfile;
import com.jobmatcher.profile.CandidateProfileRepository;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.VacancyParser;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/** Tools the model calls while matching a vacancy against the candidate. */
@Component
public class VacancyTools {

	private final CandidateProfileRepository candidateProfileRepository;

	private final VacancyParser vacancyParser;

	public VacancyTools(CandidateProfileRepository candidateProfileRepository, VacancyParser vacancyParser) {
		this.candidateProfileRepository = candidateProfileRepository;
		this.vacancyParser = vacancyParser;
	}

	@Tool(description = """
			Returns the candidate's profile: headline, location, years of experience, target grade, skills, \
			languages with levels, work experience with highlights, education, and preferences for work format, \
			relocation and minimum salary. Call it once before assessing a vacancy; it is the only source of facts \
			about the candidate.""")
	public CandidateProfile getCandidateProfile() {
		return candidateProfileRepository.get();
	}

	@Tool(description = """
			Extracts the structured fields of a job vacancy from its text: title, company, location, work format, \
			grade, salary, required and nice-to-have skills, required languages and relocation. Fields the vacancy \
			doesn't state are null. Call it once with the full vacancy text.""")
	public Vacancy parseVacancy(
			@ToolParam(description = "The full vacancy text exactly as received, without shortening or editing it") String text) {
		return vacancyParser.parse(text);
	}
}
