package com.jobmatcher.match;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * How well a vacancy fits the candidate.
 *
 * @param score overall fit from 0 to 100
 * @param matchedSkills vacancy requirements the candidate meets
 * @param gaps vacancy requirements the candidate doesn't meet
 * @param redFlags conditions that conflict with the candidate's preferences, or warning signs about the role
 * @param recommendation whether to apply
 * @param recommendationRationale the main reason for the recommendation
 */
public record MatchResult(
		@JsonPropertyDescription("Overall fit from 0 to 100") @Min(0) @Max(100) int score,
		@JsonPropertyDescription("Vacancy requirements the candidate meets") @NotNull List<@Valid Evidence> matchedSkills,
		@JsonPropertyDescription("Vacancy requirements the candidate doesn't meet") @NotNull List<@Valid Evidence> gaps,
		@JsonPropertyDescription("Conflicts with the candidate's preferences, or warning signs about the role")
		@NotNull List<@Valid Evidence> redFlags,
		@JsonPropertyDescription("Whether the candidate should apply") @NotNull Recommendation recommendation,
		@JsonPropertyDescription("The main reason for the recommendation") @NotNull @Valid Evidence recommendationRationale) {
}
