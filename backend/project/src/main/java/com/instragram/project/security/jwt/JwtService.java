package com.instragram.project.security.jwt;

import com.instragram.project.model.AppUser;
import com.instragram.project.security.users.AppUserPrincipal;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtService {

	// HS256 needs a key of at least 256 bits.
	private static final int MIN_KEY_BYTES = 32;

	private static final String USER_ID_CLAIM = "uid";
	private static final String VERSION_CLAIM = "ver";

	private final SecretKey signingKey;

	/**
	 * @param base64Secret
	 *           the JWT_SECRET env var (via jwt.secret): base64 of at least 32
	 *           random bytes. Startup fails if it is missing, not base64, or too
	 *           short.
	 */
	public JwtService(@Value("${jwt.secret:}") String base64Secret) {
		if (base64Secret == null || base64Secret.isBlank()) {
			throw new IllegalStateException(
			      "JWT_SECRET is not set. Set it to base64 of 32+ random bytes before starting the backend.");
		}
		byte[] keyBytes;
		try {
			keyBytes = Base64.getDecoder().decode(base64Secret.trim());
		} catch (IllegalArgumentException e) {
			throw new IllegalStateException("JWT_SECRET is not valid base64.", e);
		}
		if (keyBytes.length < MIN_KEY_BYTES) {
			throw new IllegalStateException("JWT_SECRET decodes to " + keyBytes.length + " bytes; at least "
			      + MIN_KEY_BYTES + " are required.");
		}
		this.signingKey = Keys.hmacShaKeyFor(keyBytes);
	}

	/**
	 * The subject is the username, which can change and be taken by someone else
	 * later. So the token also carries the user's id ("uid") and token version
	 * ("ver"), and {@link #validateToken} requires both to match the account.
	 */
	public String generateToken(AppUser user) {
		Map<String, Object> claims = new HashMap<>();
		claims.put("role", "ROLE_USER");
		claims.put(USER_ID_CLAIM, user.getId());
		claims.put(VERSION_CLAIM, user.getTokenVersion());
		return Jwts.builder()
		           .claims()
		           .add(claims)
		           .subject(user.getUsername())
		           .issuedAt(new Date(System.currentTimeMillis()))
		           .expiration(new Date(System.currentTimeMillis() + 1000 * 60 * 60 * 24)) // 24 hours
		           .and()
		           .signWith(getKey())
		           .compact();
	}

	private SecretKey getKey() {
		return signingKey;
	}

	public String extractUsername(String token) {
		return extractClaim(token, Claims::getSubject);
	}

	public String extractRole(String token) {
		return extractClaim(token, claims -> claims.get("role", String.class));
	}

	private <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
		final Claims claims = extractAllClaims(token);
		return claimsResolver.apply(claims);
	}

	private Claims extractAllClaims(String token) {
		return Jwts.parser()
		           .verifyWith(getKey())
		           .build()
		           .parseSignedClaims(token)
		           .getPayload();
	}

	/**
	 * Valid only if the token names this account (same username and user id), was
	 * issued at its current token version, and has not expired. Tokens from before
	 * the uid/ver claims existed have neither, so they are rejected.
	 */
	public boolean validateToken(String token, AppUserPrincipal principal) {
		Claims claims = extractAllClaims(token);
		AppUser user = principal.getAppUser();
		return claims.getSubject()
		             .equals(user.getUsername())

		      && user.getId()
		             .equals(claims.get(USER_ID_CLAIM, Long.class))

		      && Integer.valueOf(user.getTokenVersion())
		                .equals(claims.get(VERSION_CLAIM, Integer.class))

		      && !claims.getExpiration()
		                .before(new Date());
	}
}