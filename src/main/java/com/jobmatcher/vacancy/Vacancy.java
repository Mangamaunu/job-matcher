package com.jobmatcher.vacancy;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * Structured view of a job vacancy, extracted from its text.
 *
 * @param title job title as written in the vacancy
 * @param company hiring company
 * @param location city and/or country, or the region allowed for remote work; {@code null} if not stated
 * @param workFormat office, hybrid or remote
 * @param grade seniority level; {@code null} if not stated
 * @param salary salary details; {@code null} if the vacancy mentions no salary
 * @param requiredSkills skills the vacancy lists as mandatory
 * @param niceToHaveSkills skills the vacancy lists as a plus
 * @param languages human languages required
 * @param relocation {@code true} if relocation support is offered, {@code false} if explicitly not, {@code null} if
 *     not mentioned
 */
public record Vacancy(
		@JsonPropertyDescription("Job title as written in the vacancy") @NotBlank String title,
		@JsonPropertyDescription("Hiring company") @NotBlank String company,
		@JsonPropertyDescription("City and/or country, or the region allowed for remote work; null if not stated")
		@Nullable String location,
		@JsonPropertyDescription("Office, hybrid or remote") @NotNull WorkFormat workFormat,
		@JsonPropertyDescription("Seniority level; null if not stated") @Nullable Grade grade,
		@JsonPropertyDescription("Salary details; null if no salary is mentioned") @Valid @Nullable Salary salary,
		@JsonPropertyDescription("Skills listed as mandatory") @NotNull List<@NotBlank String> requiredSkills,
		@JsonPropertyDescription("Skills listed as a plus") @NotNull List<@NotBlank String> niceToHaveSkills,
		@JsonPropertyDescription("Human languages required") @NotNull List<@Valid LanguageRequirement> languages,
		@JsonPropertyDescription("True if relocation support is offered, false if explicitly not, null if not mentioned")
		@Nullable Boolean relocation) {
}
