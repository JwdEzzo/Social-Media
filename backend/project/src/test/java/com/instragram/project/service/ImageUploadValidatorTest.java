package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.instragram.project.exception.BadRequestException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Plain unit test (B23): the type comes from the bytes, never from the client. */
class ImageUploadValidatorTest {

	private final ImageUploadValidator validator = new ImageUploadValidator();

	private static byte[] bytes(int... values) {
		byte[] out = new byte[values.length];
		for (int i = 0; i < values.length; i++) {
			out[i] = (byte) values[i];
		}
		return out;
	}

	private static byte[] ascii(String s) {
		return s.getBytes(StandardCharsets.US_ASCII);
	}

	@Test
	void acceptsJpeg() {
		byte[] jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01);
		assertEquals("image/jpeg", validator.requireAllowedType(jpeg, "bad"));
	}

	@Test
	void acceptsPng() {
		byte[] png = bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R');
		assertEquals("image/png", validator.requireAllowedType(png, "bad"));
	}

	@Test
	void acceptsGif() {
		assertEquals("image/gif", validator.requireAllowedType(ascii("GIF89a\u0001\u0000\u0001\u0000"), "bad"));
	}

	@Test
	void acceptsWebp() {
		byte[] webp = ascii("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ");
		assertEquals("image/webp", validator.requireAllowedType(webp, "bad"));
	}

	@Test
	void rejectsSvg() {
		byte[] svg = ascii("<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>");
		BadRequestException ex = assertThrows(BadRequestException.class,
		      () -> validator.requireAllowedType(svg, "Not allowed."));
		assertEquals("Not allowed.", ex.getMessage());
	}

	@Test
	void rejectsSvgWithXmlProlog() {
		byte[] svg = ascii("<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"/>");
		assertThrows(BadRequestException.class, () -> validator.requireAllowedType(svg, "bad"));
	}

	@Test
	void rejectsHtml() {
		byte[] html = ascii("<!DOCTYPE html><html><body><script>alert(1)</script></body></html>");
		assertThrows(BadRequestException.class, () -> validator.requireAllowedType(html, "bad"));
	}

	@Test
	void rejectsOtherImageFormats() {
		// BMP is a real image but not on the allowlist
		byte[] bmp = bytes('B', 'M', 0x3A, 0, 0, 0, 0, 0, 0, 0, 0x36, 0, 0, 0, 0x28, 0);
		assertThrows(BadRequestException.class, () -> validator.requireAllowedType(bmp, "bad"));
	}

	@Test
	void rejectsEmptyAndNull() {
		assertThrows(BadRequestException.class, () -> validator.requireAllowedType(new byte[0], "bad"));
		assertThrows(BadRequestException.class, () -> validator.requireAllowedType(null, "bad"));
	}
}
