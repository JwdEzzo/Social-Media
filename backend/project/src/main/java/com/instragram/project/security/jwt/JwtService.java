package com.instragram.project.security.jwt;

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
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

@Service
public class JwtService {

	// HS256 needs a key of at least 256 bits.
	private static final int MIN_KEY_BYTES = 32;

	private final SecretKey signingKey;

	/**
	 * @param base64Secret the JWT_SECRET env var (via jwt.secret): base64 of at
	 *                     least 32 random bytes. Startup fails if it is missing,
	 *                     not base64, or too short.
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

	public String generateToken(String username) {
		Map<String, Object> claims = new HashMap<>();
		claims.put("role", "ROLE_USER");
		return Jwts.builder().claims().add(claims).subject(username).issuedAt(new Date(System.currentTimeMillis()))
				.expiration(new Date(System.currentTimeMillis() + 1000 * 60 * 60 * 24)) // 24 hours
				.and().signWith(getKey()).compact();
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
		return Jwts.parser().verifyWith(getKey()).build().parseSignedClaims(token).getPayload();
	}

	public Boolean validateToken(String token, UserDetails userDetails) {
		String username = extractUsername(token);
		return (username.equals(userDetails.getUsername()) && !isTokenExpired(token));
	}

	private Boolean isTokenExpired(String token) {
		return extractExpiration(token).before(new Date());
	}

	private Date extractExpiration(String token) {
		return extractClaim(token, Claims::getExpiration);
	}
}