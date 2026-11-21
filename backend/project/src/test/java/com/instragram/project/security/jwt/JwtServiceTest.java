package com.instragram.project.security.jwt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import com.instragram.project.security.users.AppUserPrincipal;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.Test;

/** Plain unit test: no Spring context, no DB. */
class JwtServiceTest {

	// 32 random-looking bytes, base64-encoded. Test-only; never used at runtime.
	private static final String VALID_SECRET = Base64.getEncoder()
	                                                 .encodeToString(
	                                                       "0123456789abcdef0123456789abcdef".getBytes());

	// The key that used to be hardcoded in JwtService (and is in git history).
	private static final String LEAKED_LITERAL = "oOH5jWkeT6vxI1BOz3CH6pM4xyWNjfs6hsCFSveApo8=";

	private static AppUser user(long id, String username, int tokenVersion) {
		AppUser u = new AppUser();
		u.setId(id);
		u.setUsername(username);
		u.setTokenVersion(tokenVersion);
		return u;
	}

	@Test
	void tokenRoundTripsWithConfiguredSecret() {
		JwtService service = new JwtService(VALID_SECRET);
		AppUser alice = user(7, "alice", 0);
		String token = service.generateToken(alice);
		assertEquals("alice", service.extractUsername(token));
		assertTrue(service.validateToken(token, new AppUserPrincipal(alice)));
	}

	// B19: a password change bumps the version, so older tokens stop working.
	@Test
	void tokenFromBeforePasswordChangeIsRejected() {
		JwtService service = new JwtService(VALID_SECRET);
		AppUser alice = user(7, "alice", 0);
		String old = service.generateToken(alice);
		alice.setTokenVersion(1);
		assertFalse(service.validateToken(old, new AppUserPrincipal(alice)));
		assertTrue(service.validateToken(service.generateToken(alice), new AppUserPrincipal(alice)));
	}

	// B19: after a rename, someone else can register the old name. A token for
	// the old owner must not log in as the new one.
	@Test
	void tokenForReusedUsernameIsRejected() {
		JwtService service = new JwtService(VALID_SECRET);
		String oldOwners = service.generateToken(user(7, "alice", 0));
		assertFalse(service.validateToken(oldOwners, new AppUserPrincipal(user(8, "alice", 0))));
	}

	// Tokens issued before the uid/ver claims existed are not accepted.
	@Test
	void tokenWithoutIdAndVersionClaimsIsRejected() {
		JwtService service = new JwtService(VALID_SECRET);
		String legacy = Jwts.builder()
		                    .subject("alice")
		                    .claim("role", "ROLE_USER")
		                    .expiration(new Date(System.currentTimeMillis() + 60_000))
		                    .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(VALID_SECRET)))
		                    .compact();
		assertFalse(service.validateToken(legacy, new AppUserPrincipal(user(7, "alice", 0))));
	}

	@Test
	void tokenForgedWithLeakedKeyIsRejected() {
		JwtService service = new JwtService(VALID_SECRET);
		// Exactly how the old code signed: the literal's ASCII bytes as an HMAC key.
		String forged = Jwts.builder()
		                    .subject("victim")
		                    .expiration(new Date(System.currentTimeMillis() + 60_000))
		                    .signWith(Keys.hmacShaKeyFor(LEAKED_LITERAL.getBytes()))
		                    .compact();
		assertThrows(JwtException.class, () -> service.extractUsername(forged));
	}

	@Test
	void missingSecretFailsStartup() {
		assertThrows(IllegalStateException.class, () -> new JwtService(""));
		assertThrows(IllegalStateException.class, () -> new JwtService(null));
	}

	@Test
	void secretShorterThan32BytesFailsStartup() {
		String short16 = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes());
		assertThrows(IllegalStateException.class, () -> new JwtService(short16));
	}

	@Test
	void nonBase64SecretFailsStartup() {
		assertThrows(IllegalStateException.class, () -> new JwtService("not base64 !!!"));
	}
}
