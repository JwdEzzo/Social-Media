package com.instragram.project.security.ratelimit;

import com.instragram.project.exception.TooManyRequestsException;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Throttles login and sign-up per client IP. <br>
 * <ul>
 * <li>Login failures are counted per (IP, username). Someone on another IP
 * can't lock a user out, and a successful login clears the count.</li>
 * <li>All login attempts are also counted per IP, which stops one client from
 * trying a common password against many usernames.</li>
 * <li>Sign-up attempts are counted per IP. Sign-up says whether an email
 * already has an account, so this keeps that check from being used to test
 * email addresses in bulk.</li>
 * </ul>
 * The IP is the TCP peer address. Behind a reverse proxy this would be the
 * proxy, and the forwarded header would have to be trusted first.
 */
@Component
public class AuthThrottle {

	private static final Duration WINDOW = Duration.ofMinutes(15);

	private final AttemptLimiter loginFailuresPerUser;
	private final AttemptLimiter loginAttemptsPerIp;
	private final AttemptLimiter signUpsPerIp;

	public AuthThrottle() {
		this(Clock.systemUTC());
	}

	AuthThrottle(Clock clock) {
		this.loginFailuresPerUser = new AttemptLimiter(5, WINDOW, clock);
		this.loginAttemptsPerIp = new AttemptLimiter(30, WINDOW, clock);
		this.signUpsPerIp = new AttemptLimiter(10, WINDOW, clock);
	}

	/** Call before checking the password. Throws 429 if this client must wait. */
	public void beforeLogin(String ip, String username) {
		throwIfLimited(loginAttemptsPerIp, ip, "Too many login attempts. Please try again later.");
		throwIfLimited(loginFailuresPerUser, userKey(ip, username),
				"Too many failed login attempts. Please try again later.");
		loginAttemptsPerIp.record(ip);
	}

	public void loginFailed(String ip, String username) {
		loginFailuresPerUser.record(userKey(ip, username));
	}

	public void loginSucceeded(String ip, String username) {
		loginFailuresPerUser.reset(userKey(ip, username));
	}

	/** Call before creating the account. Throws 429 if this client must wait. */
	public void beforeSignUp(String ip) {
		throwIfLimited(signUpsPerIp, ip, "Too many sign-up attempts. Please try again later.");
		signUpsPerIp.record(ip);
	}

	private static void throwIfLimited(AttemptLimiter limiter, String key, String message) {
		long wait = limiter.secondsUntilAllowed(key);
		if (wait > 0) {
			throw new TooManyRequestsException(message, wait);
		}
	}

	// Lower-cased so "Alice" and "alice" share one counter.
	private static String userKey(String ip, String username) {
		return ip + '|' + (username == null ? "" : username.toLowerCase(Locale.ROOT));
	}
}
