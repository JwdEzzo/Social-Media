package com.instragram.project.support;

import com.instragram.project.storage.ImageStorage;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** An {@link ImageStorage} in a map, for unit tests that check what is stored or deleted. */
public class InMemoryImageStorage implements ImageStorage {

	private final Map<String, byte[]> objects = new HashMap<>();

	@Override
	public void put(String key, byte[] data, String contentType) {
		objects.put(key, data);
	}

	@Override
	public void delete(String key) {
		objects.remove(key);
	}

	@Override
	public void deleteAll(Collection<String> keys) {
		keys.forEach(objects::remove);
	}

	@Override
	public String presignedGetUrl(String key) {
		return "memory://" + key;
	}

	public boolean contains(String key) {
		return objects.containsKey(key);
	}
}
