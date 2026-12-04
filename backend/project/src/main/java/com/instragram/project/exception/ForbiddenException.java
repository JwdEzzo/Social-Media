package com.instragram.project.exception;

/**
 * Authenticated, but acting on another user's resource. Answers 403. Prefer it to
 * Spring's AccessDeniedException in services: GlobalExceptionHandler handles this
 * one like every other application error.
 */
public class ForbiddenException extends BaseException {

	public ForbiddenException(String message) {
		super(message);
	}

	public ForbiddenException(String message, Throwable cause) {
		super(message, cause);
	}
}
