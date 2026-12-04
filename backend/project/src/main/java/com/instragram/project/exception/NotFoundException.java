package com.instragram.project.exception;

/** A requested resource doesn't exist. Answers 404. */
public class NotFoundException extends BaseException {

	public NotFoundException(String message) {
		super(message);
	}

	/** Keeps the cause, so its stack trace isn't lost. */
	public NotFoundException(String message, Throwable cause) {
		super(message, cause);
	}
}
