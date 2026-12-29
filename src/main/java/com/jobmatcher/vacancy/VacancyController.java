package com.jobmatcher.vacancy;

import com.jobmatcher.llm.RequestDeadline;
import com.jobmatcher.match.MatchResult;
import com.jobmatcher.match.MatchService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/vacancies")
public class VacancyController {

	private final VacancyParser vacancyParser;

	private final MatchService matchService;

	private final RequestDeadline requestDeadline;

	public VacancyController(VacancyParser vacancyParser, MatchService matchService, RequestDeadline requestDeadline) {
		this.vacancyParser = vacancyParser;
		this.matchService = matchService;
		this.requestDeadline = requestDeadline;
	}

	/** Extracts the structured fields of a vacancy from its text. */
	@PostMapping("/parse")
	public Vacancy parse(@Valid @RequestBody ParseRequest request) {
		return requestDeadline.run(() -> vacancyParser.parse(request.text()));
	}

	/** Assesses how well the vacancy fits the candidate, with a quote from the vacancy for every finding. */
	@PostMapping("/match")
	public MatchResult match(@Valid @RequestBody MatchRequest request) {
		return requestDeadline.run(() -> matchService.match(request.text()));
	}
}
