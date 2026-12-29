package com.jobmatcher.llm;

import org.springframework.ai.chat.client.ChatClientBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class LlmConfiguration {

	/** Puts the {@link RequestDeadline} on every {@code ChatClient} built from the application's builder. */
	@Bean
	ChatClientBuilderCustomizer requestDeadlineCustomizer(RequestDeadline requestDeadline) {
		return builder -> builder.defaultAdvisors(requestDeadline);
	}
}
