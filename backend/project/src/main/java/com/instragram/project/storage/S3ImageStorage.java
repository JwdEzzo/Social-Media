package com.instragram.project.storage;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.instragram.project.exception.StorageException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.Delete;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** {@link ImageStorage} on any S3-compatible API (R2 in prod, MinIO in dev and tests). */
@Component
public class S3ImageStorage implements ImageStorage {

	// S3's limit for one DeleteObjects request
	private static final int MAX_KEYS_PER_DELETE = 1000;

	private final S3Client client;
	private final S3Presigner presigner;
	private final String bucket;
	private final Duration urlTtl;

	// Key -> presigned URL. Entries expire after 5/6 of the URL's TTL (50 of 60
	// minutes), so the same image keeps the same <img src> (the browser cache works)
	// and a URL handed out always has at least 1/6 of its life left.
	private final Cache<String, String> urls;

	public S3ImageStorage(S3Client client, S3Presigner presigner, StorageProperties props) {
		this.client = client;
		this.presigner = presigner;
		this.bucket = props.bucket();
		this.urlTtl = props.urlTtl();
		this.urls = Caffeine.newBuilder()
		      .expireAfterWrite(urlTtl.multipliedBy(5).dividedBy(6))
		      .maximumSize(10_000)
		      .build();
	}

	@Override
	public void put(String key, byte[] data, String contentType) {
		try {
			PutObjectRequest request = PutObjectRequest.builder()
			      .bucket(bucket)
			      .key(key)
			      .contentType(contentType)
			      .build();
			client.putObject(request, RequestBody.fromBytes(data));
		} catch (SdkException e) {
			throw new StorageException("Storing " + key + " failed", e);
		}
	}

	@Override
	public void delete(String key) {
		try {
			client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
		} catch (SdkException e) {
			throw new StorageException("Deleting " + key + " failed", e);
		}
		urls.invalidate(key);
	}

	@Override
	public void deleteAll(Collection<String> keys) {
		List<ObjectIdentifier> ids = keys.stream().map(k -> ObjectIdentifier.builder().key(k).build()).toList();
		List<List<ObjectIdentifier>> batches = new ArrayList<>();
		for (int i = 0; i < ids.size(); i += MAX_KEYS_PER_DELETE) {
			batches.add(ids.subList(i, Math.min(i + MAX_KEYS_PER_DELETE, ids.size())));
		}

		for (List<ObjectIdentifier> batch : batches) {
			DeleteObjectsResponse response;
			try {
				// quiet: the response lists only the keys that failed
				DeleteObjectsRequest request = DeleteObjectsRequest.builder()
				      .bucket(bucket)
				      .delete(Delete.builder().objects(batch).quiet(true).build())
				      .build();
				response = client.deleteObjects(request);
			} catch (SdkException e) {
				throw new StorageException("Deleting " + batch.size() + " objects failed", e);
			}
			// DeleteObjects answers 200 even when some keys failed
			if (response.hasErrors() && !response.errors().isEmpty()) {
				throw new StorageException(
				      "Deleting " + response.errors().size() + " of " + batch.size() + " objects failed", null);
			}
		}
		urls.invalidateAll(keys);
	}

	@Override
	public String presignedGetUrl(String key) {
		return urls.get(key, this::presign);
	}

	private String presign(String key) {
		return presigner
		      .presignGetObject(b -> b.signatureDuration(urlTtl).getObjectRequest(r -> r.bucket(bucket).key(key)))
		      .url()
		      .toString();
	}
}
