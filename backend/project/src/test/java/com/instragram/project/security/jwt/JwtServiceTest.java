package com.instragram.project.security.jwt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.Test;

/** Plain unit test: no Spring context, no DB. */
class JwtServiceTest {

	// 32 random-looking bytes, base64-encoded. Test-only; never used at runtime.
	private static final String VALID_SECRET = Base64.getEncoder().encodeToString(
			"0123456789abcdef0123456789abcdef".getBytes());

	// The key that used to be hardcoded in JwtService (and is in git history).
	private static final String LEAKED_LITERAL = "oOH5jWkeT6vxI1BOz3CH6pM4xyWNjfs6hsCFSveApo8=";

	@Test
	void tokenRoundTripsWithConfiguredSecret() {
		JwtService service = new JwtService(VALID_SECRET);
		String token = service.generateToken("alice");
		assertEquals("alice", service.extractUsername(token));
	}

	@Test
	void tokenForgedWithLeakedKeyIsRejected() {
		JwtService service = new JwtService(VALID_SECRET);
		// Exactly how the old code signed: the literal's ASCII bytes as an HMAC key.
		String forged = Jwts.builder().subject("victim")
				.expiration(new Date(System.currentTimeMillis() + 60_000))
				.signWith(Keys.hmacShaKeyFor(LEAKED_LITERAL.getBytes())).compact();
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
