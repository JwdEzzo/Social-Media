package com.instragram.project.service;

import com.instragram.project.exception.BadRequestException;
import java.util.Set;
import org.apache.tika.Tika;
import org.springframework.stereotype.Component;

/**
 * Decides what an uploaded image really is (B23). <br>
 * The client's {@code Content-Type} is never trusted: it is just a header the
 * client chooses. The type is detected from the file's leading bytes (its
 * "magic number") and must be one of {@link #ALLOWED_TYPES}. The caller stores
 * the detected type, which is what the image endpoints later send back. <br>
 * SVG is left out on purpose: it is XML that can carry {@code <script>}, so
 * serving one from the API origin would be stored XSS.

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
	 * <pre>
	 * Tika tika = new Tika();
	 * tika.detect(new byte[]{(byte)0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}); // → "image/png"
	 * tika.detect("GIF89a...".getBytes());// → "image/gif"
	 * tika.detect("<html><body>hi</body></html>".getBytes()); // → "text/html"
	 * tika.detect(new byte[]{1, 2, 3, 4}); // → "application/octet-stream"
	 * </pre>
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
