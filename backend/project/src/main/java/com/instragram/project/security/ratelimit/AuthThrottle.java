package com.instragram.project.security.ratelimit;

import com.instragram.project.exception.TooManyRequestsException;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Bucket4j limits on login and sign-up, refilled gradually over 15 minutes.
 * Login failures count per (IP, username), so another IP can't lock a user out.
 * Sign-up is limited because it reveals whether an email is registered. The IP
 * is the TCP peer; behind a proxy, the forwarded header must be trusted first.
 */
@Component
public class AuthThrottle {

	private static final Duration PERIOD = Duration.ofMinutes(15);

	private final KeyedBuckets loginFailuresPerUser;
	private final KeyedBuckets loginAttemptsPerIp;
	private final KeyedBuckets signUpsPerIp;

	public AuthThrottle() {
		this(TimeMeter.SYSTEM_NANOTIME);
	}

	AuthThrottle(TimeMeter timeMeter) {
		this.loginFailuresPerUser = new KeyedBuckets(5, PERIOD, timeMeter);
		this.loginAttemptsPerIp = new KeyedBuckets(30, PERIOD, timeMeter);
		this.signUpsPerIp = new KeyedBuckets(10, PERIOD, timeMeter);
	}

	/** Call before checking the password. Throws 429 if this client must wait. */
	public void beforeLogin(String ip, String username) {
		long wait = loginFailuresPerUser.secondsUntilAvailable(userKey(ip, username));
		if (wait > 0) {
			throw new TooManyRequestsException("Too many failed login attempts. Please try again later.", wait);
		}
		wait = loginAttemptsPerIp.tryConsume(ip);
		if (wait > 0) {
			throw new TooManyRequestsException("Too many login attempts. Please try again later.", wait);
		}
	}

	public void loginFailed(String ip, String username) {
		loginFailuresPerUser.tryConsume(userKey(ip, username));
	}

	public void loginSucceeded(String ip, String username) {
		loginFailuresPerUser.reset(userKey(ip, username));
	}

	/** Call before creating the account. Throws 429 if this client must wait. */
	public void beforeSignUp(String ip) {
		long wait = signUpsPerIp.tryConsume(ip);
		if (wait > 0) {
			throw new TooManyRequestsException("Too many sign-up attempts. Please try again later.", wait);
		}
	}

	// Lower-cased so "Alice" and "alice" share one bucket.
	private static String userKey(String ip, String username) {
		return ip + '|' + (username == null ? "" : username.toLowerCase(Locale.ROOT));
	}
}
