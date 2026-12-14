package com.jobmatcher.match;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Checks that every quote of a {@link MatchResult} occurs in the vacancy text. Both are compared after normalisation:
 * Unicode compatibility forms, lower case, typographic quotes and dashes replaced by their ASCII forms, runs of
 * whitespace collapsed to one space, and quote marks around the whole quote removed.
 */
public final class QuoteVerifier {

	private static final Pattern WHITESPACE = Pattern.compile("\\s+");

	private static final Pattern SINGLE_QUOTES = Pattern.compile("[‘’‚‛′]");

	private static final Pattern DOUBLE_QUOTES = Pattern.compile("[“”„‟″«»]");

	private static final Pattern DASHES = Pattern.compile("[‐‑‒–—―−]");

	private static final Pattern SURROUNDING_QUOTES = Pattern.compile("^[\"']+|[\"']+$");

	private QuoteVerifier() {
	}

	/**
	 * Returns one {@code path: message} line per quote that doesn't occur in the vacancy text, e.g.
	 * {@code gaps[1].quote: not found in the vacancy text}; empty if all quotes occur. Blank quotes are skipped: Bean
	 * Validation reports them.
	 */
	public static List<String> verify(MatchResult result, String vacancyText) {
		String text = normalize(vacancyText);
		List<String> errors = new ArrayList<>();
		check("matchedSkills", result.matchedSkills(), text, errors);
		check("gaps", result.gaps(), text, errors);
		check("redFlags", result.redFlags(), text, errors);
		if (result.recommendationRationale() != null) {
			checkQuote("recommendationRationale.quote", result.recommendationRationale().quote(), text, errors);
		}
		return errors;
	}

	static String normalize(String value) {
		String result = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
		result = SINGLE_QUOTES.matcher(result).replaceAll("'");
		result = DOUBLE_QUOTES.matcher(result).replaceAll("\"");
		result = DASHES.matcher(result).replaceAll("-");
		return WHITESPACE.matcher(result).replaceAll(" ").strip();
	}

	private static void check(String field, List<Evidence> evidence, String text, List<String> errors) {
		if (evidence == null) {
			return;
		}
		for (int i = 0; i < evidence.size(); i++) {
			if (evidence.get(i) != null) {
				checkQuote(field + "[" + i + "].quote", evidence.get(i).quote(), text, errors);
			}
		}
	}

	private static void checkQuote(String path, String quote, String text, List<String> errors) {
		if (quote == null || quote.isBlank()) {
			return;
		}
		String normalized = SURROUNDING_QUOTES.matcher(normalize(quote)).replaceAll("").strip();
		if (!normalized.isEmpty() && !text.contains(normalized)) {
			errors.add(path + ": not found in the vacancy text; copy the passage exactly");
		}
	}
}
