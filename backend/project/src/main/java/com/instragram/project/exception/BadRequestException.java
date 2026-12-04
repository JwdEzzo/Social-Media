package com.instragram.project.exception;

/** The request's values can't be acted on. Answers 400. */
public class BadRequestException extends BaseException {

	// The request field the problem is about, or null for a form-level error
	private final String field;

	public BadRequestException(String message) {
		super(message);
		this.field = null;
	}

	public BadRequestException(String message, Throwable cause) {
		super(message, cause);
		this.field = null;
	}

	// Ties the message to one input, so the form can show it under that field
	public BadRequestException(String field, String message) {
		super(message);
		this.field = field;
	}

	public String getField() {
		return field;
	}
}
