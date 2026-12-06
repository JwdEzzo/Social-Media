package com.instragram.project.storage;

import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code app.storage.*}: where images are stored.
 *
 * @param endpoint       the S3 API as the backend reaches it (compose: http://minio:9000)
 * @param publicEndpoint the S3 API as the browser reaches it (compose: http://localhost:9000).
 *                       Presigned URLs are signed for this host; for R2 it equals endpoint.
 * @param region         {@code auto} for R2; MinIO accepts anything
 * @param urlTtl         how long a presigned GET URL is valid
 * @param callTimeout    longest a storage call may take, retries included. Uploads run
 *                       inside the DB transaction, so this caps how long a stalled
 *                       storage service can hold a pooled connection.
 * @param attemptTimeout longest a single HTTP attempt may take before the SDK retries
 */
@Validated
@ConfigurationProperties("app.storage")
public record StorageProperties(@NotBlank String endpoint, @NotBlank String publicEndpoint, @NotBlank String bucket,
      @NotBlank String accessKey, @NotBlank String secretKey, @DefaultValue("auto") String region,
      @DefaultValue("1h") Duration urlTtl, @DefaultValue("10s") Duration callTimeout,
      @DefaultValue("5s") Duration attemptTimeout) {
}
