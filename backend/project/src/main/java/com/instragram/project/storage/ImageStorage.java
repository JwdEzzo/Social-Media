package com.instragram.project.storage;

import java.util.Collection;

/**
 * Image bytes in a private bucket. The database keeps only the key; clients get
 * short-lived signed URLs. {@code put}, {@code delete} and {@code deleteAll} throw
 * {@link com.instragram.project.exception.StorageException} when storage fails.
 */
public interface ImageStorage {

	void put(String key, byte[] data, String contentType);

	void delete(String key);

	/** Deletes every key; a missing key is not an error. */
	void deleteAll(Collection<String> keys);

	/** A signed GET URL for the key, the same one for repeated calls within its cache window. */
	String presignedGetUrl(String key);
}
