package com.jobmatcher.profile;

import com.jobmatcher.vacancy.Grade;
import com.jobmatcher.vacancy.SalaryPeriod;
import com.jobmatcher.vacancy.WorkFormat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.List;

/**
 * The candidate that vacancies are matched against, as taken from their LinkedIn profile.
 *
 * @param name full name
 * @param headline one-line professional summary, e.g. the LinkedIn headline
 * @param location where the candidate lives, e.g. {@code Barcelona, Spain}
 * @param yearsOfExperience years of professional experience in the field
 * @param targetGrade the grade the candidate is looking for
 * @param skills skill names, in the same short form the vacancy parser uses, e.g. {@code Python}, {@code RAG}
 * @param languages human languages the candidate speaks
 * @param experience jobs, most recent first
 * @param education degrees and courses, most recent first
 * @param preferences what the candidate wants from a job
 */
public record CandidateProfile(
		@NotBlank String name,
		@Nullable String headline,
		@Nullable String location,
		@NotNull @PositiveOrZero Integer yearsOfExperience,
		@NotNull Grade targetGrade,
		@NotEmpty List<@NotBlank String> skills,
		@NotNull List<@Valid Language> languages,
		@NotNull List<@Valid Experience> experience,
		@NotNull List<@Valid Education> education,
		@NotNull @Valid Preferences preferences) {

	/**
	 * A human language the candidate speaks.
	 *
	 * @param language language name in English, e.g. {@code Spanish}
	 * @param level CEFR level or a word such as {@code native} or {@code fluent}
	 */
	public record Language(@NotBlank String language, @NotBlank String level) {
	}

	/**
	 * One job.
	 *
	 * @param company employer
	 * @param role job title
	 * @param period when, as written on LinkedIn, e.g. {@code Mar 2021 - Present}
	 * @param highlights what the candidate did and achieved there, one point per entry
	 */
	public record Experience(
			@NotBlank String company,
			@NotBlank String role,
			@NotBlank String period,
			@NotNull List<@NotBlank String> highlights) {
	}

	/**
	 * One degree or course.
	 *
	 * @param institution university or school
	 * @param degree degree and field, e.g. {@code MSc Computer Science}
	 * @param period when, e.g. {@code 2014 - 2016}; {@code null} if not given
	 */
	public record Education(@NotBlank String institution, @NotBlank String degree, @Nullable String period) {
	}

	/**
	 * What the candidate wants from a job.
	 *
	 * @param workFormats acceptable work formats
	 * @param relocation {@code true} if willing to relocate, {@code false} if not
	 * @param minSalary the lowest acceptable base salary; {@code null} if the candidate sets none
	 */
	public record Preferences(
			@NotEmpty List<@NotNull WorkFormat> workFormats,
			@NotNull Boolean relocation,
			@Nullable @Valid MinSalary minSalary) {
	}

	/**
	 * A salary threshold.
	 *
	 * @param amount the amount, e.g. {@code 70000}
	 * @param currency ISO 4217 code, e.g. {@code EUR}
	 * @param period time unit the amount is quoted for
	 */
	public record MinSalary(
			@NotNull @PositiveOrZero BigDecimal amount,
			@NotNull @Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code of three upper-case letters") String currency,
			@NotNull SalaryPeriod period) {
	}
}
