package com.instragram.project.support;

import java.net.URI;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * The one MinIO container for the whole test JVM, with its bucket created. Shared and left to Ryuk
 * for the same reasons as {@link SharedPostgres}.
 */
public final class SharedMinio {

	public static final String BUCKET = "test-images";

	// The official minio/minio image is no longer published; Chainguard's rebuild is.
	// It runs as uid 65532, which can't write the container's /data, so run as root.
	public static final MinIOContainer MINIO = new MinIOContainer(
	      DockerImageName.parse("cgr.dev/chainguard/minio").asCompatibleSubstituteFor("minio/minio"))
	      .withCreateContainerCmdModifier(cmd -> cmd.withUser("0"));

	// For test checks only (does an object exist?); the app has its own client
	private static final S3Client CLIENT;

	static {
		MINIO.start();
		CLIENT = S3Client.builder()
		      .endpointOverride(URI.create(MINIO.getS3URL()))
		      .region(Region.US_EAST_1)
		      .forcePathStyle(true)
		      .credentialsProvider(StaticCredentialsProvider
		            .create(AwsBasicCredentials.create(MINIO.getUserName(), MINIO.getPassword())))
		      .build();
		CLIENT.createBucket(b -> b.bucket(BUCKET));
	}

	private SharedMinio() {
	}

	public static boolean exists(String key) {
		try {
			CLIENT.headObject(b -> b.bucket(BUCKET).key(key));
			return true;
		} catch (S3Exception e) {
			if (e.statusCode() == 404) {
				return false;
			}
			throw e;
		}
	}
}
