package com.jobmatcher.match;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class QuoteVerifierTest {

	private static final String VACANCY_TEXT = """
			Senior Java Engineer – Payments
			We don’t hire juniors.
			Must know   Kafka and
			Spring Boot.
			Salary: 70–80k EUR.""";

	@Test
	void acceptsQuotesCopiedExactly() {
		MatchResult result = result(List.of(evidence("Senior Java Engineer")), List.of(evidence("Salary: 70–80k EUR.")),
				List.of(evidence("We don’t hire juniors.")), evidence("Payments"));

		assertThat(QuoteVerifier.verify(result, VACANCY_TEXT)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "senior JAVA engineer", "Must know Kafka and Spring Boot.", "must know\tkafka  and\nspring",
			"We don't hire juniors", "Senior Java Engineer - Payments", "70-80k EUR", "\"We don’t hire juniors.\"",
			"'Must know Kafka'", "  Spring Boot.  ", "Senior Java Engineer" })
	void acceptsQuotesThatDifferOnlyInCaseSpacingQuoteMarksOrDashes(String quote) {
		assertThat(QuoteVerifier.verify(result(List.of(evidence(quote)), List.of(), List.of(), evidence("Kafka")),
				VACANCY_TEXT))
			.isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "Must know Kafka and Docker", "Must know Kafka ... Spring Boot",
			"Senior Java Engineer, Payments", "Kafka is required", "Senior Java Engineers" })
	void rejectsQuotesNotInTheText(String quote) {
		assertThat(QuoteVerifier.verify(result(List.of(evidence(quote)), List.of(), List.of(), evidence("Kafka")),
				VACANCY_TEXT))
			.containsExactly("matchedSkills[0].quote: not found in the vacancy text; copy the passage exactly");
	}

	@Test
	void reportsEveryMissingQuoteByItsPathInFieldOrder() {
		MatchResult result = result(List.of(evidence("Senior Java Engineer"), evidence("Must know Go")),
				List.of(evidence("Kubernetes")), List.of(evidence("Unpaid overtime")), evidence("Great fit"));

		assertThat(QuoteVerifier.verify(result, VACANCY_TEXT)).containsExactly(
				"matchedSkills[1].quote: not found in the vacancy text; copy the passage exactly",
				"gaps[0].quote: not found in the vacancy text; copy the passage exactly",
				"redFlags[0].quote: not found in the vacancy text; copy the passage exactly",
				"recommendationRationale.quote: not found in the vacancy text; copy the passage exactly");
	}

	/** Blank and missing parts are Bean Validation's to report; the verifier only checks quotes it can look for. */
	@Test
	void skipsBlankQuotesAndMissingParts() {
		MatchResult blankQuotes = result(List.of(evidence(""), evidence("   ")), List.of(), List.of(), evidence(null));
		MatchResult missingParts = new MatchResult(50, null, null, null, Recommendation.SKIP, null);

		assertThat(QuoteVerifier.verify(blankQuotes, VACANCY_TEXT)).isEmpty();
		assertThat(QuoteVerifier.verify(missingParts, VACANCY_TEXT)).isEmpty();
	}

	@Test
	void normalizesCaseWhitespaceQuotesAndDashes() {
		assertThat(QuoteVerifier.normalize("  We Don’t\n\tuse “Kafka” — ever  ")).isEqualTo(
				"we don't use \"kafka\" - ever");
	}

	private static MatchResult result(List<Evidence> matchedSkills, List<Evidence> gaps, List<Evidence> redFlags,
			Evidence rationale) {
		return new MatchResult(70, matchedSkills, gaps, redFlags, Recommendation.APPLY_WITH_CAVEATS, rationale);
	}

	private static Evidence evidence(String quote) {
		return new Evidence("point", quote);
	}
}
