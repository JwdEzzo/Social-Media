package com.instragram.project.storage;

import java.net.URI;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * The S3 client (internal endpoint) and presigner (public endpoint). Both use
 * path-style URLs ({@code host/bucket/key}): MinIO needs them and R2 accepts them.
 */
@Configuration
@EnableConfigurationProperties(StorageProperties.class)
public class StorageConfig {

	@Bean
	public S3Client s3Client(StorageProperties props) {
		return S3Client.builder()
		      .credentialsProvider(credentials(props))
		      .region(Region.of(props.region()))
		      .endpointOverride(URI.create(props.endpoint()))
		      .forcePathStyle(true)
		      // SDK 2.30+ adds CRC checksums to every request by default; MinIO and R2
		      // reject or mishandle some of them. Send them only where S3 requires one.
		      .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
		      .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
		      // Without these a storage service that stalls holds the caller's DB
		      // connection for 30s per attempt, and ten stalled uploads drain the pool.
		      .overrideConfiguration(o -> o.apiCallTimeout(props.callTimeout())
		            .apiCallAttemptTimeout(props.attemptTimeout()))
		      .build();
	}

	@Bean
	public S3Presigner s3Presigner(StorageProperties props) {
		return S3Presigner.builder()
		      .credentialsProvider(credentials(props))
		      .region(Region.of(props.region()))
		      // A presigned URL's signature covers the host, so sign for the host the browser uses
		      .endpointOverride(URI.create(props.publicEndpoint()))
		      .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
		      .build();
	}

	private static StaticCredentialsProvider credentials(StorageProperties props) {
		return StaticCredentialsProvider.create(AwsBasicCredentials.create(props.accessKey(), props.secretKey()));
	}
}
