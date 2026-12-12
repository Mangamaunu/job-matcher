package com.jobmatcher.vacancy;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;

/**
 * Human language the vacancy asks for.
 *
 * @param language language name in English, e.g. {@code Spanish}
 * @param level required level as stated (CEFR level, "fluent", "native"), or {@code null} if not stated
 */
public record LanguageRequirement(
		@JsonPropertyDescription("Language name in English, e.g. Spanish") @NotBlank String language,
		@JsonPropertyDescription("Required level as stated, e.g. B2 or fluent; null if not stated") @Nullable String level) {
}
