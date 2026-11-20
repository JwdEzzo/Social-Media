package com.instragram.project.security.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts events per key in fixed time windows, in memory. <br>
 * Enough for one backend instance: counters reset on restart and are not
 * shared between instances. Each key's window starts at its first event and
 * lasts {@code window}; once it ends, the count starts again from zero.
 */
public class AttemptLimiter {

	// Above this many keys, the next record() drops expired windows first.
	private static final int CLEANUP_THRESHOLD = 10_000;

	private record Window(Instant start, int count) {
	}

	private final int maxAttempts;
	private final Duration window;
	private final Clock clock;
	private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

	public AttemptLimiter(int maxAttempts, Duration window, Clock clock) {
		this.maxAttempts = maxAttempts;
		this.window = window;
		this.clock = clock;
	}

	/**
	 * @return how many seconds until {@code key} may try again, or 0 if it is
	 *         under the limit now.
	 */
	public long secondsUntilAllowed(String key) {
		Window w = windows.get(key);
		Instant now = clock.instant();
		if (w == null || isExpired(w, now) || w.count() < maxAttempts) {
			return 0;
		}
		Instant end = w.start().plus(window);
		// Round up so a client that waits Retry-After seconds is never early.
		return Math.max(1, (Duration.between(now, end).toMillis() + 999) / 1000);
	}

	/** Counts one event for {@code key}. */
	public void record(String key) {
		Instant now = clock.instant();
		if (windows.size() > CLEANUP_THRESHOLD) {
			windows.values().removeIf(w -> isExpired(w, now));
		}
		windows.compute(key, (k, w) -> (w == null || isExpired(w, now)) ? new Window(now, 1)
				: new Window(w.start(), w.count() + 1));
	}

	/** Forgets {@code key}, for example after a successful login. */
	public void reset(String key) {
		windows.remove(key);
	}

	private boolean isExpired(Window w, Instant now) {
		return !now.isBefore(w.start().plus(window));
	}
}
