package com.jobmatcher.match;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;

/**
 * One finding of a match, backed by the vacancy text.
 *
 * @param point the finding in one sentence
 * @param quote the passage of the vacancy text that supports it, copied exactly
 */
public record Evidence(
		@JsonPropertyDescription("The finding in one sentence") @NotBlank String point,
		@JsonPropertyDescription("The supporting passage, copied exactly from the vacancy text") @NotBlank String quote) {
}
