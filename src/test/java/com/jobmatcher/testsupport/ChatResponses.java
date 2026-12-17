package com.jobmatcher.testsupport;

import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Builds the {@link ChatResponse}s a mocked {@link ChatModel} returns, so tests run without the network. */
public final class ChatResponses {

	private static final AtomicInteger TOOL_CALL_IDS = new AtomicInteger();

	private ChatResponses() {
	}

	/**
	 * Returns a mocked {@link ChatModel} whose default options are set. {@code ChatClient} reads them on every call
	 * and fails with a {@link NullPointerException} if they are missing.
	 */
	public static ChatModel mockChatModel() {
		ChatModel model = mock(ChatModel.class);
		when(model.getOptions()).thenReturn(AnthropicChatOptions.builder().build());
		return model;
	}

	/** A final answer whose text is {@code text}, typically the JSON the structured output is read from. */
	public static ChatResponse text(String text) {
		return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
	}

	/** A final answer whose text is {@code text}, with the token usage the provider reports for it. */
	public static ChatResponse text(String text, int inputTokens, int outputTokens) {
		return new ChatResponse(List.of(new Generation(new AssistantMessage(text))),
				ChatResponseMetadata.builder().usage(new DefaultUsage(inputTokens, outputTokens)).build());
	}

	/** An answer in which the model asks for the given tool calls instead of answering. */
	public static ChatResponse toolCalls(AssistantMessage.ToolCall... toolCalls) {
		AssistantMessage message = AssistantMessage.builder().content("").toolCalls(List.of(toolCalls)).build();
		return new ChatResponse(List.of(new Generation(message)));
	}

	/**
	 * A call of the tool {@code name} with {@code argumentsJson} as its arguments, e.g. {@code "{}"} or
	 * {@code "{\"text\":\"...\"}"}. Each call gets a unique id, so the tool results can be matched to it.
	 */
	public static AssistantMessage.ToolCall toolCall(String name, String argumentsJson) {
		return new AssistantMessage.ToolCall("call_" + TOOL_CALL_IDS.incrementAndGet(), "function", name,
				argumentsJson);
	}
}
