package com.jobmatcher.llm;

import org.jspecify.annotations.Nullable;

/**
 * A model's structured answer before validation.
 *
 * @param text the answer as the model returned it
 * @param value the converted answer, or {@code null} if it couldn't be read as the requested type
 * @param conversionError why the conversion failed, or {@code null} if it succeeded
 * @param <T> the requested type
 */
public record RawAnswer<T>(String text, @Nullable T value, @Nullable String conversionError) {
}
