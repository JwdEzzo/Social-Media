package com.instragram.project.exception;

/** A resource already exists. Answers 409. */
public class AlreadyExistsException extends BaseException {

	public AlreadyExistsException(String message) {
		super(message);
	}

	/** Keeps the cause, so its stack trace isn't lost. */
	public AlreadyExistsException(String message, Throwable cause) {
		super(message, cause);
	}
}
