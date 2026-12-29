package com.jobmatcher.llm;

import com.jobmatcher.testsupport.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The application's {@code ChatClient.Builder}, the one the parser and the matcher use, checks the deadline. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class LlmConfigurationTest {

	private static final MutableClock CLOCK = new MutableClock();

	@MockitoBean
	private ChatModel chatModel;

	@Autowired
	private ChatClient.Builder chatClientBuilder;

	@Autowired
	private RequestDeadline requestDeadline;

	@BeforeEach
	void giveTheModelOptions() {
		when(chatModel.getOptions()).thenReturn(AnthropicChatOptions.builder().build());
	}

	@Test
	void applicationChatClientsRefuseCallsAfterTheDeadline() {
		ChatClient client = chatClientBuilder.build();

		assertThatExceptionOfType(RequestTimeoutException.class).isThrownBy(() -> requestDeadline.run(() -> {
			CLOCK.advance(Duration.ofSeconds(61));
			return client.prompt("late").call().content();
		}));
		verify(chatModel, never()).call(any(Prompt.class));
	}

	@TestConfiguration
	static class ControlledClock {

		@Bean
		@Primary
		RequestDeadline controlledRequestDeadline() {
			return new RequestDeadline(Duration.ofSeconds(60), CLOCK);
		}
	}
}
