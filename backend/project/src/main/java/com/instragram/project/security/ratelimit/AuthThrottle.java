package com.instragram.project.security.ratelimit;

import com.instragram.project.exception.TooManyRequestsException;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Throttles login and sign-up per client IP with Bucket4j token buckets. Each
 * limit below is "N per 15 minutes", refilled gradually (one token every
 * 15/N minutes), so a blocked client waits minutes, not the whole window.
 * <ul>
 * <li>Login failures: 5 per (IP, username). Someone on another IP can't lock a
 * user out, and a successful login clears the count.</li>
 * <li>Login attempts: 30 per IP. Stops one client from trying a common
 * password against many usernames.</li>
 * <li>Sign-up attempts: 10 per IP. Sign-up says whether an email already has
 * an account, so this keeps that check from being used to test email
 * addresses in bulk.</li>
 * </ul>
 * The IP is the TCP peer address. Behind a reverse proxy this would be the
 * proxy, and the forwarded header would have to be trusted first.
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
