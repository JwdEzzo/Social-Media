package com.instragram.project.exception;

/**
 * The caller isn't authenticated: bad login, or a missing, expired or malformed
 * token. Answers 401. A caller who is known but not allowed gets
 * {@link ForbiddenException} instead.
 */
public class UnauthorizedException extends BaseException {

	public UnauthorizedException(String message) {
		super(message);
	}

	public UnauthorizedException(String message, Throwable cause) {
		super(message, cause);
	}
}
