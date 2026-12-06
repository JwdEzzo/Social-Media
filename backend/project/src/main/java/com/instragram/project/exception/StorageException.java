package com.instragram.project.exception;

/**
 * Object storage refused or could not be reached. Answers 503 with a generic
 * message. Deliberately not a {@link BaseException}: those messages go to the
 * client, and this one names keys and wraps the SDK's error (hosts, buckets).
 */
public class StorageException extends RuntimeException {

	public StorageException(String message, Throwable cause) {
		super(message, cause);
	}
}
