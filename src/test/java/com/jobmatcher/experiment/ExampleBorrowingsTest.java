package com.jobmatcher.experiment;

import com.jobmatcher.vacancy.LanguageRequirement;
import com.jobmatcher.vacancy.Vacancy;
import com.jobmatcher.vacancy.WorkFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExampleBorrowingsTest {

	private static final String TEXT = """
			We build backend services in Python and Go. Experience with machine
			learning is a plus. You will work in English.""";

	/** A label without skills or languages, so that only the text decides. */
	private static final Vacancy NO_SKILLS = vacancy(List.of(), List.of(), List.of());

	private final ExampleBorrowings borrowings = new ExampleBorrowings(List.of(
			vacancy(List.of("Python", "Node.js"), List.of("Machine Learning", "Open source"), List.of()),
			vacancy(List.of("C++", "Kubernetes"), List.of(), List.of("German"))));

	@Test
	void findsExampleNamesTheParseListsButTheTextDoesNotContain() {
		Vacancy parsed = vacancy(List.of("Python", "Go", "Kubernetes"), List.of("Machine learning", "Node.js"),
				List.of("English", "German"));

		assertThat(borrowings.in(NO_SKILLS, parsed, TEXT)).containsExactly("Node.js", "Kubernetes", "German");
	}

	@Test
	void ignoresParsedNamesThatAreNotInTheExamples() {
		Vacancy parsed = vacancy(List.of("Rust", "Terraform"), List.of(), List.of("French"));

		assertThat(borrowings.in(NO_SKILLS, parsed, TEXT)).isEmpty();
	}

	@Test
	void matchesNamesAsTheFieldComparatorDoes() {
		Vacancy parsed = vacancy(List.of("NodeJS", "c++"), List.of(), List.of());

		assertThat(borrowings.in(NO_SKILLS, parsed, TEXT)).containsExactly("Node.js", "C++");
		assertThat(borrowings.in(NO_SKILLS, parsed, "We use NodeJS and C++.")).isEmpty();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			Kubernetes | We deploy to KUBERNETES.            | false
			Kubernetes | We deploy to Kubernetes-based infra | false
			Kubernetes | We deploy to MicroKubernetesCloud.  | true
			C++        | Strong C skills.                    | true
			C++        | Strong C++ skills.                  | false
			Node.js    | Built on Node.js 22.                | false
			Open source | notable open-source contributions  | false
			Open-source | We publish open source software.   | false
			Open source | Open - source work                 | false
			Open source | We publish opensource tools.       | true
			Open source | Source code is open.               | true
			""")
	void looksForWholeNamesInTheText(String skill, String text, boolean borrowed) {
		Vacancy parsed = vacancy(List.of(skill), List.of(), List.of());

		assertThat(borrowings.in(NO_SKILLS, parsed, text)).hasSize(borrowed ? 1 : 0);
	}

	@Test
	void ignoresNamesTheLabelHas() {
		Vacancy label = vacancy(List.of("Kubernetes"), List.of(), List.of());
		Vacancy parsed = vacancy(List.of("Kubernetes", "Node.js"), List.of(), List.of());

		assertThat(borrowings.in(label, parsed, TEXT)).containsExactly("Node.js");
	}

	@Test
	void findsNothingInAFailedParse() {
		assertThat(borrowings.in(NO_SKILLS, null, TEXT)).isEmpty();
	}

	@Test
	void readsTheFewShotExampleLabels() {
		ExampleBorrowings fewShot = ExampleBorrowings.fromFewShotExamples();
		Vacancy parsed = vacancy(List.of("Elasticsearch", "Python"), List.of(), List.of("English"));

		assertThat(fewShot.in(NO_SKILLS, parsed, "A Python role.")).containsExactly("Elasticsearch", "English");
	}

	private static Vacancy vacancy(List<String> required, List<String> niceToHave, List<String> languages) {
		return new Vacancy("Engineer", "Acme", null, WorkFormat.REMOTE, null, null, required, niceToHave,
				languages.stream().map(language -> new LanguageRequirement(language, null)).toList(), null);
	}
}
