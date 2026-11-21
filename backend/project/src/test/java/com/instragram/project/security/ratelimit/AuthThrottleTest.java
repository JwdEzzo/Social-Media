package com.instragram.project.security.ratelimit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.instragram.project.exception.TooManyRequestsException;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Plain unit test (B21): no Spring context, no sleeping. */
class AuthThrottleTest {

	/** A Bucket4j clock the test moves by hand. */
	private static final class ManualTime implements TimeMeter {
		private long nanos = 1_000_000_000L;

		void advance(Duration d) {
			nanos += d.toNanos();
		}

		@Override
		public long currentTimeNanos() {
			return nanos;
		}

		@Override
		public boolean isWallClockBased() {
			return false;
		}
	}

	private static void failLogins(AuthThrottle t, String ip, String user, int n) {
		for (int i = 0; i < n; i++) {
			t.beforeLogin(ip, user);
			t.loginFailed(ip, user);
		}
	}

	// 5 per 15 min refills one token every 3 min: 1 min in, 2 min are left.
	@Test
	void sixthAttemptAfterFiveFailuresIsRefusedWithRetryAfter() {
		ManualTime time = new ManualTime();
		AuthThrottle t = new AuthThrottle(time);
		failLogins(t, "1.1.1.1", "alice", 5);
		time.advance(Duration.ofMinutes(1));
		TooManyRequestsException ex = assertThrows(TooManyRequestsException.class,
		      () -> t.beforeLogin("1.1.1.1", "alice"));
		assertEquals(Duration.ofMinutes(2).toSeconds(), ex.getRetryAfterSeconds());
	}

	@Test
	void oneMoreAttemptAfterOneRefillPeriodThenBlockedAgain() {
		ManualTime time = new ManualTime();
		AuthThrottle t = new AuthThrottle(time);
		failLogins(t, "1.1.1.1", "alice", 5);
		time.advance(Duration.ofMinutes(3));
		failLogins(t, "1.1.1.1", "alice", 1);
		assertThrows(TooManyRequestsException.class, () -> t.beforeLogin("1.1.1.1", "alice"));
	}

	@Test
	void usernameCaseDoesNotGiveExtraAttempts() {
		AuthThrottle t = new AuthThrottle(new ManualTime());
		failLogins(t, "1.1.1.1", "alice", 5);
		assertThrows(TooManyRequestsException.class, () -> t.beforeLogin("1.1.1.1", "ALICE"));
	}

	@Test
	void otherIpAndOtherUserAreNotBlocked() {
		AuthThrottle t = new AuthThrottle(new ManualTime());
		failLogins(t, "1.1.1.1", "alice", 5);
		assertDoesNotThrow(() -> t.beforeLogin("2.2.2.2", "alice"));
		assertDoesNotThrow(() -> t.beforeLogin("1.1.1.1", "bob"));
	}

	@Test
	void successfulLoginClearsFailures() {
		AuthThrottle t = new AuthThrottle(new ManualTime());
		failLogins(t, "1.1.1.1", "alice", 4);
		t.beforeLogin("1.1.1.1", "alice");
		t.loginSucceeded("1.1.1.1", "alice");
		failLogins(t, "1.1.1.1", "alice", 4);
		assertDoesNotThrow(() -> t.beforeLogin("1.1.1.1", "alice"));
	}

	// Password spraying: one IP, a different username each time.
	@Test
	void thirtyFirstLoginFromOneIpIsRefused() {
		AuthThrottle t = new AuthThrottle(new ManualTime());
		for (int i = 0; i < 30; i++) {
			t.beforeLogin("1.1.1.1", "user" + i);
		}
		assertThrows(TooManyRequestsException.class, () -> t.beforeLogin("1.1.1.1", "user30"));
	}

	@Test
	void eleventhSignUpFromOneIpIsRefused() {
		AuthThrottle t = new AuthThrottle(new ManualTime());
		for (int i = 0; i < 10; i++) {
			t.beforeSignUp("1.1.1.1");
		}
		assertThrows(TooManyRequestsException.class, () -> t.beforeSignUp("1.1.1.1"));
		assertDoesNotThrow(() -> t.beforeSignUp("2.2.2.2"));
	}
}
