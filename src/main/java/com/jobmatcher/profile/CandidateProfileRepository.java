package com.jobmatcher.profile;

import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * Holds the {@link CandidateProfile} read from the YAML file at {@code job-matcher.profile-path}, e.g.
 * {@code classpath:profile/candidate.yaml} or {@code file:/path/to/candidate.yaml}. The file is read and validated
 * once, when the bean is created, so a missing, malformed or invalid profile stops the application at startup. Changes
 * to the file take effect after a restart.
 */
@Repository
public class CandidateProfileRepository {

	private static final YAMLMapper YAML_MAPPER = YAMLMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	private final CandidateProfile profile;

	public CandidateProfileRepository(@Value("${job-matcher.profile-path}") Resource profileFile, Validator validator) {
		this.profile = read(profileFile);
		List<String> errors = validator.validate(profile)
			.stream()
			.map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
			.sorted()
			.toList();
		if (!errors.isEmpty()) {
			throw new IllegalStateException(
					"Candidate profile " + profileFile.getDescription() + " is invalid: " + String.join("; ", errors));
		}
	}

	public CandidateProfile get() {
		return profile;
	}

	private static CandidateProfile read(Resource profileFile) {
		if (!profileFile.isReadable()) {
			throw new IllegalStateException(
					"Candidate profile not found or not readable: " + profileFile.getDescription());
		}
		try (InputStream in = profileFile.getInputStream()) {
			return YAML_MAPPER.readValue(in, CandidateProfile.class);
		}
		catch (IOException | JacksonException ex) {
			throw new IllegalStateException(
					"Candidate profile " + profileFile.getDescription() + " could not be read: " + ex.getMessage(), ex);
		}
	}
}
