package com.instragram.project.security.ratelimit;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.EstimationProbe;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One Bucket4j bucket per key, all with the same limit. In-memory, so per
 * instance; to share them, swap the map for a Bucket4j ProxyManager (e.g.
 * bucket4j-redis).
 */
public class KeyedBuckets {

	// Above this many keys, full buckets are dropped before adding a new one.
	private static final int CLEANUP_THRESHOLD = 10_000;

	private final long capacity;
	private final Duration period;
	private final TimeMeter timeMeter;
	private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

	public KeyedBuckets(long capacity, Duration period, TimeMeter timeMeter) {
		this.capacity = capacity;
		this.period = period;
		this.timeMeter = timeMeter;
	}

	/**
	 * Takes one token from {@code key}'s bucket if it has one.
	 *
	 * @return 0 if a token was taken, otherwise the seconds until one is
	 *         available (nothing is taken).
	 */
	public long tryConsume(String key) {
		ConsumptionProbe probe = bucket(key).tryConsumeAndReturnRemaining(1);
		return probe.isConsumed() ? 0 : toSeconds(probe.getNanosToWaitForRefill());
	}

	/**
	 * @return 0 if {@code key} has a token now, otherwise the seconds until it
	 *         does. Takes nothing.
	 */
	public long secondsUntilAvailable(String key) {
		Bucket bucket = buckets.get(key);
		if (bucket == null) {
			return 0;
		}
		EstimationProbe probe = bucket.estimateAbilityToConsume(1);
		return probe.canBeConsumed() ? 0 : toSeconds(probe.getNanosToWaitForRefill());
	}

	/** Forgets {@code key}, so its next bucket starts full. */
	public void reset(String key) {
		buckets.remove(key);
	}

	private Bucket bucket(String key) {
		if (buckets.size() > CLEANUP_THRESHOLD) {
			// A full bucket behaves exactly like a new one, so dropping it loses nothing.
			buckets.values().removeIf(b -> b.getAvailableTokens() >= capacity);
		}
		return buckets.computeIfAbsent(key, k -> Bucket.builder()
		      .addLimit(limit -> limit.capacity(capacity)
		            .refillGreedy(capacity, period))
		      .withCustomTimePrecision(timeMeter)
		      .build());
	}

	// Rounded up so a client that waits Retry-After seconds is never early.
	private static long toSeconds(long nanos) {
		return Math.max(1, (nanos + 999_999_999) / 1_000_000_000);
	}
}
