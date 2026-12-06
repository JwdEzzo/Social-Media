package com.instragram.project.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.instragram.project.support.SharedMinio;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * {@code S3ImageStorage} against a real MinIO: what the mocked unit test can't show
 * (the bucket is private, a presigned URL really serves the bytes, MinIO accepts
 * the SDK's DeleteObjects request).
 */
class S3ImageStorageIntegrationTest extends IntegrationTestBase {

	private static String newKey() {
		return "posts/" + UUID.randomUUID() + ".png";
	}

	@Test
	void put_thenPresignedUrl_servesTheSameBytesAndType() throws Exception {
		// Arrange
		String key = newKey();
		byte[] bytes = {1, 2, 3, 4};
		imageStorage.put(key, bytes, "image/png");

		// Act
		HttpResponse<byte[]> response = fetch(imageStorage.presignedGetUrl(key));

		// Assert
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type")).hasValue("image/png");
		assertThat(response.body()).isEqualTo(bytes);
	}

	// Catches the bucket being public: an unsigned URL must not serve the image.
	@Test
	void unsignedUrl_isRefused() throws Exception {
		// Arrange
		String key = newKey();
		imageStorage.put(key, new byte[]{1}, "image/png");

		// Act
		HttpResponse<byte[]> response = fetch(SharedMinio.MINIO.getS3URL() + "/" + SharedMinio.BUCKET + "/" + key);

		// Assert
		assertThat(response.statusCode()).isEqualTo(403);
	}

	@Test
	void delete_removesTheObject() {
		// Arrange
		String key = newKey();
		imageStorage.put(key, new byte[]{1}, "image/png");

		// Act
		imageStorage.delete(key);

		// Assert
		assertThat(storedObjectExists(key)).isFalse();
	}

	// Also proves MinIO accepts the SDK's DeleteObjects request (its checksum header).
	@Test
	void deleteAll_removesEveryObject() {
		// Arrange
		List<String> keys = List.of(newKey(), newKey(), newKey());
		keys.forEach(k -> imageStorage.put(k, new byte[]{1}, "image/png"));

		// Act
		imageStorage.deleteAll(keys);

		// Assert
		assertThat(keys).noneMatch(this::storedObjectExists);
	}
}
