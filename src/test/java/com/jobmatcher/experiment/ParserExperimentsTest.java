package com.jobmatcher.experiment;

import com.jobmatcher.eval.EvalDataset;
import com.jobmatcher.eval.EvalDataset.EvalCase;
import com.jobmatcher.prompt.Prompts;
import jakarta.validation.Validator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Entry point of the parser experiments, which compare the parser's {@link Variant}s against the real model. Excluded
 * from the normal build; run it with
 * <pre>{@code
 * set -a; source .env; set +a
 * ./mvnw test -Dsurefire.excludedGroups= -Dgroups=experiment \
 *   -Dexperiment.variants=baseline,prompt,few-shot,no-rule -Dexperiment.runs=3
 * }</pre>
 * Both properties are optional; their defaults are the values above ({@link ExperimentSettings}). The results go to
 * {@code target/experiments/<yyyy-MM-dd-HHmm>/} ({@link ExperimentResults}). The settings and the
 * API key are checked before the Spring context starts, so a mistake costs no model call. The model settings repeat
 * those in {@code src/main/resources/application.yml}, since the test {@code application.yml} replaces it.
 */
@Tag("experiment")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
		properties = { "spring.ai.anthropic.api-key=${ANTHROPIC_API_KEY}",
				"spring.ai.anthropic.chat.model=${ANTHROPIC_MODEL:claude-sonnet-5-5}",
				"spring.ai.anthropic.chat.max-tokens=4096" })
class ParserExperimentsTest {

	private static ExperimentSettings settings;

	@Autowired
	private ChatModel chatModel;

	@Autowired
	private Prompts prompts;

	@Autowired
	private Validator validator;

	@BeforeAll
	static void checkSetup() {
		settings = ExperimentSettings.fromSystemProperties();
		String key = System.getenv("ANTHROPIC_API_KEY");
		assertThat(key == null ? System.getProperty("ANTHROPIC_API_KEY") : key)
			.as("ANTHROPIC_API_KEY is not set; load it with: set -a; source .env; set +a")
			.isNotBlank();
	}

	@Test
	void runsExperiments() {
		List<Variant> variants = settings.variants().stream().map(name -> Variant.named(name, prompts)).toList();
		List<EvalCase> cases = EvalDataset.load();
		int parses = variants.size() * settings.runs() * cases.size();
		System.out.printf("Experiment: variants %s, %d run(s), %d vacancies: %d parses%n", settings.variants(),
				settings.runs(), cases.size(), parses);

		LocalDateTime start = LocalDateTime.now();
		ExperimentResults results = ExperimentResults.create(ExperimentResults.ROOT, start);
		System.out.println("Results: " + results.folder().toAbsolutePath());

		List<ParseRecord> records = new ExperimentRunner(chatModel, prompts, validator, cases, System.out,
				results::append)
			.run(variants, settings.runs());

		results.writeFieldReports(records);
		results.writeSummary(ExperimentSummary.from(records, cases));
		boolean dirty = !Objects.requireNonNullElse(git("status", "--porcelain", "--untracked-files=no"), "").isEmpty();
		results.writeRunInfo(new RunInfo(chatModel.getDefaultOptions().getModel(), start,
				Duration.between(start, LocalDateTime.now()), git("rev-parse", "HEAD"), dirty, RunInfo.command(settings),
				records));
		System.out.println("Results written to " + results.folder().toAbsolutePath());
		assertThat(records).hasSize(parses);
	}

	/** Runs git with the arguments and returns its output, or {@code null} if git fails. */
	private static @Nullable String git(String... arguments) {
		try {
			Process process = new ProcessBuilder(Stream.concat(Stream.of("git"), Stream.of(arguments)).toList())
				.redirectErrorStream(true)
				.start();
			String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
			return process.waitFor() == 0 ? output : null;
		}
		catch (IOException ex) {
			return null;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return null;
		}
	}
}
