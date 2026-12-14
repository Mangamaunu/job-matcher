package com.jobmatcher.vacancy;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/vacancies/match}.
 *
 * @param text the vacancy text as copied from the posting
 */
public record MatchRequest(@NotBlank @Size(max = 50_000) String text) {
}
