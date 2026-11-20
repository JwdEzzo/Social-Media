package com.instragram.project.security.ratelimit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.instragram.project.exception.TooManyRequestsException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Plain unit test (B21): no Spring context, no sleeping. */
class AuthThrottleTest {

	/** A clock the test moves by hand. */
	private static final class TestClock extends Clock {
		private Instant now = Instant.parse("2026-11-20T12:00:00Z");

		void advance(Duration d) {
			now = now.plus(d);
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}
	}

	private static void failLogins(AuthThrottle t, String ip, String user, int n) {
		for (int i = 0; i < n; i++) {
			t.beforeLogin(ip, user);
			t.loginFailed(ip, user);
		}
	}

	@Test
	void sixthAttemptAfterFiveFailuresIsRefusedWithRetryAfter() {
		TestClock clock = new TestClock();
		AuthThrottle t = new AuthThrottle(clock);
		failLogins(t, "1.1.1.1", "alice", 5);
		clock.advance(Duration.ofMinutes(5));
		TooManyRequestsException ex = assertThrows(TooManyRequestsException.class,
				() -> t.beforeLogin("1.1.1.1", "alice"));
		assertEquals(Duration.ofMinutes(10).toSeconds(), ex.getRetryAfterSeconds());
	}

	@Test
	void usernameCaseDoesNotGiveExtraAttempts() {
		AuthThrottle t = new AuthThrottle(new TestClock());
		failLogins(t, "1.1.1.1", "alice", 5);
		assertThrows(TooManyRequestsException.class, () -> t.beforeLogin("1.1.1.1", "ALICE"));
	}

	@Test
	void otherIpAndOtherUserAreNotBlocked() {
		AuthThrottle t = new AuthThrottle(new TestClock());
		failLogins(t, "1.1.1.1", "alice", 5);
		assertDoesNotThrow(() -> t.beforeLogin("2.2.2.2", "alice"));
		assertDoesNotThrow(() -> t.beforeLogin("1.1.1.1", "bob"));
	}

	@Test
	void successfulLoginClearsFailures() {
		AuthThrottle t = new AuthThrottle(new TestClock());
		failLogins(t, "1.1.1.1", "alice", 4);
		t.beforeLogin("1.1.1.1", "alice");
		t.loginSucceeded("1.1.1.1", "alice");
		failLogins(t, "1.1.1.1", "alice", 4);
		assertDoesNotThrow(() -> t.beforeLogin("1.1.1.1", "alice"));
	}

	@Test
	void failuresExpireAfterTheWindow() {
		TestClock clock = new TestClock();
		AuthThrottle t = new AuthThrottle(clock);
		failLogins(t, "1.1.1.1", "alice", 5);
		clock.advance(Duration.ofMinutes(15));
		assertDoesNotThrow(() -> t.beforeLogin("1.1.1.1", "alice"));
	}

	// Password spraying: one IP, a different username each time.
	@Test
	void thirtyFirstLoginFromOneIpIsRefused() {
		AuthThrottle t = new AuthThrottle(new TestClock());
		for (int i = 0; i < 30; i++) {
			t.beforeLogin("1.1.1.1", "user" + i);
		}
		assertThrows(TooManyRequestsException.class, () -> t.beforeLogin("1.1.1.1", "user30"));
	}

	@Test
	void eleventhSignUpFromOneIpIsRefused() {
		AuthThrottle t = new AuthThrottle(new TestClock());
		for (int i = 0; i < 10; i++) {
			t.beforeSignUp("1.1.1.1");
		}
		assertThrows(TooManyRequestsException.class, () -> t.beforeSignUp("1.1.1.1"));
		assertDoesNotThrow(() -> t.beforeSignUp("2.2.2.2"));
	}
}
