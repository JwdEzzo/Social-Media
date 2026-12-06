package com.instragram.project.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Uploads run inside the DB transaction, so a storage endpoint that accepts the
 * connection and then never answers would hold a pooled connection for the
 * SDK's default 30s read timeout per attempt. The client built by
 * {@link StorageConfig} must give up after app.storage.call-timeout instead.
 */
class S3ClientTimeoutTest {

	private ServerSocket silentServer;
	private final List<Socket> heldOpen = new CopyOnWriteArrayList<>();
	private S3Client client;

	@BeforeEach
	void startSilentServer() throws IOException {
		silentServer = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
		Thread acceptor = new Thread(() -> {
			try {
				while (true) {
					// Accept and keep the socket, never write a byte back
					heldOpen.add(silentServer.accept());
				}
			} catch (IOException closed) {
				// the server was closed in tearDown
			}
		});
		acceptor.setDaemon(true);
		acceptor.start();
	}

	@AfterEach
	void tearDown() throws IOException {
		if (client != null) {
			client.close();
		}
		silentServer.close();
		for (Socket socket : heldOpen) {
			socket.close();
		}
	}

	@Test
	void put_givesUpAfterTheCallTimeout_whenStorageNeverAnswers() {
		// Arrange
		String endpoint = "http://127.0.0.1:" + silentServer.getLocalPort();
		StorageProperties props = new StorageProperties(endpoint, endpoint, "bucket", "ak", "sk", "auto",
		      Duration.ofHours(1), Duration.ofSeconds(1), Duration.ofMillis(300));
		client = new StorageConfig().s3Client(props);
		PutObjectRequest request = PutObjectRequest.builder().bucket("bucket").key("posts/a.png").build();

		// Act + Assert: well under the SDK's 30s default, with margin over the 1s call timeout
		SdkClientException ex = assertTimeoutPreemptively(Duration.ofSeconds(5),
		      () -> assertThrows(SdkClientException.class,
		            () -> client.putObject(request, RequestBody.fromBytes(new byte[]{1, 2, 3}))));
		assertThat(ex).hasMessageContaining("timeout");
	}
}
