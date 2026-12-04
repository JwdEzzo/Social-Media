package com.instragram.project.service;

import com.instragram.project.exception.BadRequestException;
import java.util.Set;
import org.apache.tika.Tika;
import org.springframework.stereotype.Component;

/**
 * Detects an upload's real type from its leading bytes and allows only
 * {@link #ALLOWED_TYPES}; the client's Content-Type is never trusted. No SVG: it
 * can carry {@code <script>}, which served from the API origin is stored XSS.
 */
@Component
public class ImageUploadValidator {

	static final Set<String> ALLOWED_TYPES = Set.of("image/jpeg", "image/png", "image/gif", "image/webp");

	// Thread-safe; detect(byte[]) only reads the magic bytes and ignores file names
	private final Tika tika = new Tika();

	/**
	 * @param data    the uploaded file's bytes
	 * @param message the 400 message if the file is not an allowed image
	 * @return the detected MIME type, for example {@code image/png}
	 */
	public String requireAllowedType(byte[] data, String message) {
		if (data == null || data.length == 0) {
			throw new BadRequestException(message);
		}
		String detected = tika.detect(data);
		if (!ALLOWED_TYPES.contains(detected)) {
			throw new BadRequestException(message);
		}
		return detected;
	}
}
