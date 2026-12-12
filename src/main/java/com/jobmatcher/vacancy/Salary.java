package com.jobmatcher.vacancy;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;

/**
 * Salary as stated in the vacancy. Every component is {@code null} when the vacancy doesn't state it.
 *
 * @param min lower bound, or the single amount when only one is given
 * @param max upper bound
 * @param currency ISO 4217 code, e.g. {@code EUR}
 * @param period time unit the amounts are quoted for
 */
@SalaryRange
public record Salary(
		@JsonPropertyDescription("Lower bound, or the single amount when only one is given") @PositiveOrZero @Nullable BigDecimal min,
		@JsonPropertyDescription("Upper bound") @PositiveOrZero @Nullable BigDecimal max,
		@JsonPropertyDescription("ISO 4217 currency code, e.g. EUR")
		@Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code of three upper-case letters") @Nullable String currency,
		@JsonPropertyDescription("Time unit the amounts are quoted for") @Nullable SalaryPeriod period) {
}
