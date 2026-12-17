package com.jobmatcher.experiment;

import com.jobmatcher.prompt.Prompts;
import com.jobmatcher.testsupport.TestPrompts;
import com.jobmatcher.vacancy.StructuredOutputMode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class VariantTest {

	private final Prompts prompts = TestPrompts.load();

	@Test
	void resolvesEveryVariantTheSettingsAccept() {
		assertThat(ExperimentSettings.VARIANTS).allSatisfy(
				name -> assertThat(Variant.named(name, prompts).name()).isEqualTo(name));
	}

	@Test
	void changesOneThingAgainstTheBaseline() {
		String base = prompts.vacancyParseSystem();

		assertThat(Variant.named("baseline", prompts))
			.isEqualTo(new Variant("baseline", StructuredOutputMode.NATIVE, base));
		assertThat(Variant.named("prompt", prompts)).isEqualTo(new Variant("prompt", StructuredOutputMode.PROMPT, base));
		assertThat(Variant.named("few-shot", prompts)).satisfies(variant -> {
			assertThat(variant.mode()).isEqualTo(StructuredOutputMode.NATIVE);
			assertThat(variant.systemPrompt()).startsWith(base.stripTrailing()).contains("# Examples");
		});
		assertThat(Variant.named("no-rule", prompts)).satisfies(variant -> {
			assertThat(variant.mode()).isEqualTo(StructuredOutputMode.NATIVE);
			assertThat(base).contains("Do not invent or guess.");
			assertThat(variant.systemPrompt()).doesNotContain("Do not invent or guess.");
		});
	}

	@Test
	void rejectsUnknownName() {
		assertThatIllegalArgumentException().isThrownBy(() -> Variant.named("fewshot", prompts))
			.withMessageContaining("fewshot")
			.withMessageContaining(ExperimentSettings.VARIANTS.toString());
	}
}
