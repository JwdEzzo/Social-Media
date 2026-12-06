package com.instragram.project.storage;

import java.util.Map;
import java.util.UUID;

/**
 * Object keys for uploaded images: {@code folder/uuid.ext}. The extension comes
 * from the type Tika detected, never from the client's filename (untrusted, could
 * hold {@code ../}). Every upload gets a new key, so replacing an image never
 * overwrites the old object.
 */
public final class ImageKeys {

	private static final Map<String, String> EXTENSIONS = Map.of("image/jpeg", "jpg", "image/png", "png", "image/gif",
	      "gif", "image/webp", "webp");

	private ImageKeys() {
	}

	/**
	 * @param folder      {@code posts} or {@code avatars}
	 * @param contentType the detected type, one of ImageUploadValidator's allowed types
	 */
	public static String newKey(String folder, String contentType) {
		String ext = EXTENSIONS.get(contentType);
		if (ext == null) {
			throw new IllegalArgumentException("No image extension for type " + contentType);
		}
		return folder + "/" + UUID.randomUUID() + "." + ext;
	}
}
