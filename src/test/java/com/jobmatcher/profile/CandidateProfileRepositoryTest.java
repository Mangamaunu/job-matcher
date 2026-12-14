package com.jobmatcher.profile;

import com.jobmatcher.vacancy.Grade;
import com.jobmatcher.vacancy.SalaryPeriod;
import com.jobmatcher.vacancy.WorkFormat;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class CandidateProfileRepositoryTest {

	private static final String VALID = """
			name: Jane Doe
			headline: Backend engineer
			yearsOfExperience: 8
			targetGrade: SENIOR
			skills: [Java, Kafka]
			languages:
			  - language: English
			    level: C1
			experience:
			  - company: Acme
			    role: Engineer
			    period: 2020 - Present
			    highlights: [Built APIs]
			education: []
			preferences:
			  workFormats: [REMOTE, HYBRID]
			  relocation: false
			  minSalary:
			    amount: 90000
			    currency: EUR
			    period: YEAR
			""";

	private static ValidatorFactory validatorFactory;

	@BeforeAll
	static void createValidatorFactory() {
		validatorFactory = Validation.buildDefaultValidatorFactory();
	}

	@AfterAll
	static void closeValidatorFactory() {
		validatorFactory.close();
	}

	@Test
	void readsProfileFromYaml() {
		CandidateProfile profile = repository(yaml(VALID)).get();

		assertThat(profile.name()).isEqualTo("Jane Doe");
		assertThat(profile.location()).isNull();
		assertThat(profile.targetGrade()).isEqualTo(Grade.SENIOR);
		assertThat(profile.skills()).containsExactly("Java", "Kafka");
		assertThat(profile.experience().getFirst().highlights()).containsExactly("Built APIs");
		assertThat(profile.preferences().workFormats()).containsExactly(WorkFormat.REMOTE, WorkFormat.HYBRID);
		assertThat(profile.preferences().minSalary())
			.isEqualTo(new CandidateProfile.MinSalary(new BigDecimal("90000"), "EUR", SalaryPeriod.YEAR));
	}

	/** Guards the shipped profile: an edit that breaks it should fail the build, not the application's startup. */
	@Test
	void shippedProfileIsValid() {
		CandidateProfile profile = repository(new ClassPathResource("profile/candidate.yaml")).get();

		assertThat(profile.skills()).isNotEmpty();
	}

	@Test
	void failsWhenFileIsMissing() {
		assertThatIllegalStateException().isThrownBy(() -> repository(new ClassPathResource("profile/missing.yaml")))
			.withMessageContaining("not found or not readable")
			.withMessageContaining("missing.yaml");
	}

	@Test
	void failsOnUnknownProperty() {
		assertThatIllegalStateException().isThrownBy(() -> repository(yaml(VALID + "githubUrl: https://example.com\n")))
			.withMessageContaining("could not be read")
			.withMessageContaining("githubUrl");
	}

	@Test
	void failsOnMalformedYaml() {
		assertThatIllegalStateException().isThrownBy(() -> repository(yaml("name: [Jane\nskills: Java")))
			.withMessageContaining("could not be read");
	}

	@Test
	void failsWithEveryValidationErrorByPath() {
		String invalid = VALID.replace("name: Jane Doe", "name: \"\"")
			.replace("skills: [Java, Kafka]", "skills: []")
			.replace("currency: EUR", "currency: euro");

		assertThatIllegalStateException().isThrownBy(() -> repository(yaml(invalid)))
			.withMessageContaining("is invalid")
			.withMessageContaining("name: must not be blank")
			.withMessageContaining("skills: must not be empty")
			.withMessageContaining("preferences.minSalary.currency: must be an ISO 4217 code");
	}

	private static CandidateProfileRepository repository(Resource file) {
		return new CandidateProfileRepository(file, validatorFactory.getValidator());
	}

	private static Resource yaml(String content) {
		return new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8), "test profile");
	}
}
