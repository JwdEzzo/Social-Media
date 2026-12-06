package com.instragram.project.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.exception.StorageException;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Error;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * The S3 client is mocked; the presigner is the real one from
 * {@link StorageConfig}, because presigning is a local HMAC and makes no network
 * call. The two endpoints differ, as they do in compose.
 */
@ExtendWith(MockitoExtension.class)
class S3ImageStorageTest {

	private static final StorageProperties PROPS = new StorageProperties("http://minio:9000",
	      "http://localhost:9000", "test-bucket", "ak", "sk", "auto", Duration.ofHours(1), Duration.ofSeconds(10),
	      Duration.ofSeconds(5));

	@Mock
	private S3Client client;

	private S3Presigner presigner;
	private S3ImageStorage storage;

	@BeforeEach
	void setUp() {
		presigner = new StorageConfig().s3Presigner(PROPS);
		storage = new S3ImageStorage(client, presigner, PROPS);
	}

	@AfterEach
	void tearDown() {
		presigner.close();
	}

	@Test
	void put_sendsBucketKeyAndDetectedContentType() {
		// Act
		storage.put("posts/a.png", new byte[]{1, 2, 3}, "image/png");

		// Assert
		ArgumentCaptor<PutObjectRequest> captor = ArgumentCaptor.forClass(PutObjectRequest.class);
		verify(client).putObject(captor.capture(), any(RequestBody.class));
		assertThat(captor.getValue().bucket()).isEqualTo("test-bucket");
		assertThat(captor.getValue().key()).isEqualTo("posts/a.png");
		assertThat(captor.getValue().contentType()).isEqualTo("image/png");
	}

	@Test
	void put_throwsStorageException_whenSdkFails() {
		// Arrange
		SdkClientException cause = SdkClientException.create("connect timed out to minio:9000");
		when(client.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenThrow(cause);

		// Act + Assert
		StorageException ex = assertThrows(StorageException.class,
		      () -> storage.put("posts/a.png", new byte[]{1}, "image/png"));
		assertThat(ex.getCause()).isSameAs(cause);
	}

	// S3 caps DeleteObjects at 1000 keys. Catches an account delete with more
	// images than that failing or silently leaving the rest behind.
	@Test
	void deleteAll_sendsOneRequestPer1000Keys() {
		// Arrange
		when(client.deleteObjects(any(DeleteObjectsRequest.class))).thenReturn(DeleteObjectsResponse.builder().build());
		List<String> keys = IntStream.range(0, 1001).mapToObj(i -> "posts/" + i + ".png").toList();

		// Act
		storage.deleteAll(keys);

		// Assert
		ArgumentCaptor<DeleteObjectsRequest> captor = ArgumentCaptor.forClass(DeleteObjectsRequest.class);
		verify(client, times(2)).deleteObjects(captor.capture());
		assertThat(captor.getAllValues()).extracting(r -> r.delete().objects().size()).containsExactly(1000, 1);
		assertThat(captor.getAllValues()).allMatch(r -> r.bucket().equals("test-bucket"));
	}

	@Test
	void deleteAll_sendsNothing_forNoKeys() {
		// Act
		storage.deleteAll(List.of());

		// Assert
		verifyNoInteractions(client);
	}

	// DeleteObjects answers 200 even when some keys failed; the failures are in
	// the body. Catches them being ignored.
	@Test
	void deleteAll_throwsStorageException_whenResponseListsErrors() {
		// Arrange
		DeleteObjectsResponse withError = DeleteObjectsResponse.builder()
		      .errors(S3Error.builder().key("posts/a.png").code("AccessDenied").build())
		      .build();
		when(client.deleteObjects(any(DeleteObjectsRequest.class))).thenReturn(withError);

		// Act + Assert
		assertThrows(StorageException.class, () -> storage.deleteAll(List.of("posts/a.png")));
	}

	// The signature covers the host, so the URL must name the host the browser
	// uses. Catches the presigner being built with the internal endpoint.
	@Test
	void presignedGetUrl_usesPublicEndpoint() {
		// Act
		String url = storage.presignedGetUrl("posts/a.png");

		// Assert
		assertThat(url).startsWith("http://localhost:9000/test-bucket/posts/a.png?")
		      .contains("X-Amz-Expires=3600")
		      .doesNotContain("minio:9000");
	}

	// The same image must keep the same <img src>, or the browser cache never hits.
	// X-Amz-Date has one-second resolution, so without the sleep two uncached
	// signatures made in the same second would match and the test would prove nothing.
	@Test
	void presignedGetUrl_returnsTheSameUrl_forRepeatedCalls() throws InterruptedException {
		// Act
		String first = storage.presignedGetUrl("posts/a.png");
		Thread.sleep(1100);
		String second = storage.presignedGetUrl("posts/a.png");
		String other = storage.presignedGetUrl("posts/b.png");

		// Assert
		assertThat(second).isEqualTo(first);
		assertThat(other).isNotEqualTo(first);
	}
}
