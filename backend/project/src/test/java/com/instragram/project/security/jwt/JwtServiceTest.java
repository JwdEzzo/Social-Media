package com.instragram.project.security.jwt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import com.instragram.project.security.users.AppUserPrincipal;
import io.jsonwebtoken.ExpiredJwtException;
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

	// A fresh token for an account validates against that same account. Catches a
	// signing/parsing key mismatch or a claim written under the wrong name.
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

	// A token signed with the key that is public in git history must not parse.
	// Catches a regression back to the hardcoded literal as the signing key.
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

	// No JWT_SECRET must stop startup, not fall back to some default key that
	// anyone reading the code could sign with.
	@Test
	void missingSecretFailsStartup() {
		assertThrows(IllegalStateException.class, () -> new JwtService(""));
		assertThrows(IllegalStateException.class, () -> new JwtService(null));
	}

	// A key under 256 bits is too weak for HS256. Catches the length check being
	// dropped, which would let a short secret run in production.
	@Test
	void secretShorterThan32BytesFailsStartup() {
		String short16 = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes());
		assertThrows(IllegalStateException.class, () -> new JwtService(short16));
	}

	// A secret that is not base64 (e.g. pasted raw) gets a clear startup error
	// instead of a decoder exception from deep inside the first login.
	@Test
	void nonBase64SecretFailsStartup() {
		assertThrows(IllegalStateException.class, () -> new JwtService("not base64 !!!"));
	}

	// ======================= gap tests below =======================

	// The role claim must be the same string AppUserPrincipal grants. Catches the
	// claim being renamed or dropped on one side only.
	@Test
	void extractRole_returnsRoleUser_forGeneratedToken() {
		// Arrange
		JwtService service = new JwtService(VALID_SECRET);
		String token = service.generateToken(user(7, "alice", 0));

		// Act
		String role = service.extractRole(token);

		// Assert
		assertEquals("ROLE_USER", role);
	}

	// Same id and version but the account now has a different username: a rename
	// that did not bump the version. Catches the subject check being dropped on
	// the assumption that uid alone is enough.
	@Test
	void validateToken_returnsFalse_whenUsernameChangedWithoutVersionBump() {
		// Arrange
		JwtService service = new JwtService(VALID_SECRET);
		String token = service.generateToken(user(7, "alice", 0));
		AppUserPrincipal renamed = new AppUserPrincipal(user(7, "alice_renamed", 0));

		// Act
		boolean valid = service.validateToken(token, renamed);

		// Assert
		assertFalse(valid);
	}

	/*
	 * An expired token never reaches validateToken's own expiry comparison: jjwt
	 * checks "exp" inside parseSignedClaims and throws ExpiredJwtException first.
	 * So the "!claims.getExpiration().before(new Date())" clause in validateToken
	 * cannot be the thing that rejects it. The test pins the real behaviour, the
	 * exception, because JwtFilter catches exactly that type to send "session
	 * expired". If a parser change ever stopped throwing, the clause would take
	 * over and this test would fail on the missing exception.
	 *
	 * The token is built by hand with the test's own key and every claim a real
	 * token has, so expiry is the only reason it can be rejected.
	 */
	@Test
	void validateToken_throwsExpiredJwt_whenTokenExpired() {
		// Arrange
		JwtService service = new JwtService(VALID_SECRET);
		long now = System.currentTimeMillis();
		String expired = Jwts.builder()
		                     .subject("alice")
		                     .claim("role", "ROLE_USER")
		                     .claim("uid", 7L)
		                     .claim("ver", 0)
		                     .issuedAt(new Date(now - 120_000))
		                     // one minute in the past; jjwt allows no clock skew by default
		                     .expiration(new Date(now - 60_000))
		                     .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(VALID_SECRET)))
		                     .compact();
		AppUserPrincipal alice = new AppUserPrincipal(user(7, "alice", 0));

		// Act + Assert
		assertThrows(ExpiredJwtException.class, () -> service.validateToken(expired, alice));
	}

	/*
	 * One character of the payload is changed, so the signature no longer
	 * matches. The parse must throw a JwtException (what JwtFilter catches as
	 * "invalid token"), not quietly return false or a username.
	 */
	@Test
	void validateToken_throwsJwtException_whenPayloadTampered() {
		// Arrange
		JwtService service = new JwtService(VALID_SECRET);
		String[] parts = service.generateToken(user(7, "alice", 0)).split("\\.");
		char[] payload = parts[1].toCharArray();
		// a middle character: the last one can carry unused base64 bits, so
		// changing it might decode to the same bytes
		int i = payload.length / 2;
		payload[i] = payload[i] == 'A' ? 'B' : 'A';
		String tampered = parts[0] + "." + new String(payload) + "." + parts[2];
		AppUserPrincipal alice = new AppUserPrincipal(user(7, "alice", 0));

		// Act + Assert
		assertThrows(JwtException.class, () -> service.validateToken(tampered, alice));
	}

	// A header value that is not a JWT at all must be a JwtException, so the
	// filter answers 401 instead of letting a parser error become a 500.
	@Test
	void extractUsername_throwsJwtException_whenInputIsGarbage() {
		// Arrange
		JwtService service = new JwtService(VALID_SECRET);

		// Act + Assert
		assertThrows(JwtException.class, () -> service.extractUsername("not-a-jwt"));
	}

	// A secret copied with a trailing newline or spaces (common in .env files)
	// must decode to the same key. Catches the trim() being dropped, which would
	// fail startup on base64 decoding.
	@Test
	void constructor_trimsSecret_whenSurroundedByWhitespace() {
		// Arrange
		JwtService padded = new JwtService("  " + VALID_SECRET + "\n");
		JwtService plain = new JwtService(VALID_SECRET);
		AppUser alice = user(7, "alice", 0);

		// Act: sign with one, validate with the other, which proves the keys are equal
		String token = padded.generateToken(alice);

		// Assert
		assertTrue(plain.validateToken(token, new AppUserPrincipal(alice)));
	}
}
