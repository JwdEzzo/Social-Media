package com.instragram.project.exception;

/**
 * The client hit a rate limit (login or sign-up). <br>
 * Answers {@code 429} with a {@code Retry-After} header of
 * {@link #getRetryAfterSeconds()}.
 */
public class TooManyRequestsException extends BaseException {

	private final long retryAfterSeconds;

	public TooManyRequestsException(String message, long retryAfterSeconds) {
		super(message);
		this.retryAfterSeconds = retryAfterSeconds;
	}

	public long getRetryAfterSeconds() {
		return retryAfterSeconds;
	}
}
