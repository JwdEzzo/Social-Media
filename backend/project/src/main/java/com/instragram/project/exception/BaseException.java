package com.instragram.project.exception;

/** Base of the app's exceptions. The message is sent to the client as is. */
public class BaseException extends RuntimeException {

	public BaseException(String message) {
		super(message);
	}

	public BaseException(String message, Throwable cause) {
		super(message, cause);
	}
}
