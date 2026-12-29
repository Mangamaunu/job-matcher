package com.jobmatcher.llm;

import com.jobmatcher.testsupport.MutableClock;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.jobmatcher.testsupport.ChatResponses.mockChatModel;
import static com.jobmatcher.testsupport.ChatResponses.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RequestDeadlineTest {

	private final MutableClock clock = new MutableClock();

	private final RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(60), clock);

	@Test
	void returnsTheResultOfTheWorkOnAVirtualThread() {
		assertThat(deadline.run(() -> Thread.currentThread().isVirtual())).isTrue();
	}

	@Test
	void rethrowsTheExceptionOfTheWorkAsItIs() {
		IllegalStateException failure = new IllegalStateException("call failed");

		assertThatThrownBy(() -> deadline.run(() -> {
			throw failure;
		})).isSameAs(failure);
	}

	@Test
	void rethrowsAnErrorOfTheWorkAsItIs() {
		AssertionError failure = new AssertionError("broken");

		assertThatThrownBy(() -> deadline.run(() -> {
			throw failure;
		})).isSameAs(failure);
	}

	@Test
	void interruptsWorkThatTakesLongerThanTheTimeout() throws InterruptedException {
		RequestDeadline shortDeadline = new RequestDeadline(Duration.ofMillis(100));
		CountDownLatch interrupted = new CountDownLatch(1);

		assertThatExceptionOfType(RequestTimeoutException.class).isThrownBy(() -> shortDeadline.run(() -> {
			try {
				Thread.sleep(10_000);
			}
			catch (InterruptedException ex) {
				interrupted.countDown();
			}
			return null;
		})).satisfies(ex -> assertThat(ex.getTimeout()).isEqualTo(Duration.ofMillis(100)));
		assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
	}

	@Test
	void letsModelCallsThroughBeforeTheDeadlineAndOutsideARequest() {
		ChatModel model = answeringModel();
		ChatClient client = ChatClient.builder(model).defaultAdvisors(deadline).build();

		assertThat(client.prompt("hi").call().content()).isEqualTo("ok");
		assertThat(deadline.run(() -> client.prompt("hi").call().content())).isEqualTo("ok");
		verify(model, times(2)).call(any(Prompt.class));
	}

	@Test
	void refusesModelCallsAfterTheDeadline() {
		ChatModel model = answeringModel();
		ChatClient client = ChatClient.builder(model).defaultAdvisors(deadline).build();

		assertThatExceptionOfType(RequestTimeoutException.class).isThrownBy(() -> deadline.run(() -> {
			String first = client.prompt("first").call().content();
			clock.advance(Duration.ofSeconds(60));
			return first + client.prompt("second").call().content();
		}));
		verify(model, times(1)).call(any(Prompt.class));
	}

	/** A deadline belongs to its own request: one that ran out doesn't affect the next. */
	@Test
	void givesEveryRequestItsOwnDeadline() {
		ChatModel model = answeringModel();
		ChatClient client = ChatClient.builder(model).defaultAdvisors(deadline).build();
		assertThatExceptionOfType(RequestTimeoutException.class).isThrownBy(() -> deadline.run(() -> {
			clock.advance(Duration.ofSeconds(61));
			return client.prompt("late").call().content();
		}));

		assertThat(deadline.run(() -> client.prompt("next").call().content())).isEqualTo("ok");
		verify(model, times(1)).call(any(Prompt.class));
	}

	@Test
	void wrapsACheckedExceptionOfTheWork() {
		IOException failure = new IOException("disk");

		assertThatThrownBy(() -> deadline.run(() -> {
			throw sneaky(failure);
		})).isInstanceOf(IllegalStateException.class).hasCause(failure);
	}

	private static ChatModel answeringModel() {
		ChatModel model = mockChatModel();
		when(model.call(any(Prompt.class))).thenReturn(text("ok"));
		return model;
	}

	@SuppressWarnings("unchecked")
	private static <E extends Throwable> RuntimeException sneaky(Throwable throwable) throws E {
		throw (E) throwable;
	}
}
