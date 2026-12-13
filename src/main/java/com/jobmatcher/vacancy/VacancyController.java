package com.jobmatcher.vacancy;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/vacancies")
public class VacancyController {

	private final VacancyParser vacancyParser;

	public VacancyController(VacancyParser vacancyParser) {
		this.vacancyParser = vacancyParser;
	}

	/** Extracts the structured fields of a vacancy from its text. */
	@PostMapping("/parse")
	public Vacancy parse(@Valid @RequestBody ParseRequest request) {
		return vacancyParser.parse(request.text());
	}
}
