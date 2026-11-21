package com.instragram.project.security.users;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.enums.AccountStatus;
import com.instragram.project.model.AppUser;
import com.instragram.project.security.jwt.JwtService;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;

/** Plain unit test: no Spring context, no mocks. */
class AppUserPrincipalTest {

	private static AppUser user() {
		AppUser user = new AppUser();
		user.setId(1L);
		user.setUsername("alice_user");
		user.setPassword("hashed-password");
		return user;
	}

	// Every user gets exactly ROLE_USER, and it must equal the "role" claim
	// JwtService writes. If either side is renamed alone, role checks would
	// disagree with the token.
	@Test
	void getAuthorities_isOnlyRoleUser_matchingTokenRoleClaim() {
		// Arrange
		AppUserPrincipal principal = new AppUserPrincipal(user());
		String secret = Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());
		JwtService jwtService = new JwtService(secret);

		// Act
		List<String> authorities = principal.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList();
		String tokenRole = jwtService.extractRole(jwtService.generateToken(user()));

		// Assert
		assertEquals(List.of("ROLE_USER"), authorities);
		assertEquals(tokenRole, authorities.get(0));
	}

	// The four account flags are hardwired to true, so nothing on the entity can
	// block login (a PRIVATE account is about visibility, not access). Pinned so
	// that making any of them depend on user state is a deliberate change.
	@Test
	void accountFlags_areAllTrue_regardlessOfUserState() {
		// Arrange: a private account with no posts, the least "active" user there is
		AppUser user = user();
		user.setAccountStatus(AccountStatus.PRIVATE);
		AppUserPrincipal principal = new AppUserPrincipal(user);

		// Act + Assert
		assertTrue(principal.isAccountNonExpired());
		assertTrue(principal.isAccountNonLocked());
		assertTrue(principal.isCredentialsNonExpired());
		assertTrue(principal.isEnabled());
	}
}
