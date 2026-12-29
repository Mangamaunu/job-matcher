package com.jobmatcher.llm;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Limits how long one API request may spend on the language model, all its model calls and retries together.
 * {@link #run} runs the work on a virtual thread and waits at most the timeout; then it interrupts the work and
 * throws {@link RequestTimeoutException}. As a {@link CallAdvisor} on every {@code ChatClient}, it also refuses model
 * calls once the deadline of the request they belong to has passed, so work that goes on after the timeout makes no
 * new calls; a call already under way ends at the provider client's own timeout.
 */
@Component
public class RequestDeadline implements CallAdvisor {

	private static final ScopedValue<Instant> DEADLINE = ScopedValue.newInstance();

	private final Duration timeout;

	private final Clock clock;

	@Autowired
	public RequestDeadline(@Value("${job-matcher.request-timeout}") Duration timeout) {
		this(timeout, Clock.systemUTC());
	}

	RequestDeadline(Duration timeout, Clock clock) {
		this.timeout = timeout;
		this.clock = clock;
	}

	/**
	 * Runs the work within the timeout and returns its result. An exception the work throws is rethrown as it is.
	 *
	 * @throws RequestTimeoutException if the work doesn't finish within the timeout
	 */
	public <T> T run(Supplier<T> work) {
		Instant deadline = clock.instant().plus(timeout);
		FutureTask<T> task = new FutureTask<>(() -> ScopedValue.where(DEADLINE, deadline).call(work::get));
		Thread.ofVirtual().name("model-request").start(task);
		try {
			return task.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException ex) {
			task.cancel(true);
			throw new RequestTimeoutException(timeout);
		}
		catch (ExecutionException ex) {
			if (ex.getCause() instanceof RuntimeException runtime) {
				throw runtime;
			}
			if (ex.getCause() instanceof Error error) {
				throw error;
			}
			throw new IllegalStateException(ex.getCause());
		}
		catch (InterruptedException ex) {
			task.cancel(true);
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while waiting for the language model", ex);
		}
	}

	/**
	 * Passes the call on, unless it belongs to a request whose deadline has passed. Calls outside {@link #run}, such as
	 * those of the tests and the eval, have no deadline.
	 *
	 * @throws RequestTimeoutException if the deadline has passed
	 */
	@Override
	public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
		if (DEADLINE.isBound() && !clock.instant().isBefore(DEADLINE.get())) {
			throw new RequestTimeoutException(timeout);
		}
		return chain.nextCall(request);
	}

	@Override
	public String getName() {
		return "RequestDeadline";
	}

	@Override
	public int getOrder() {
		return Ordered.HIGHEST_PRECEDENCE;
	}
}
