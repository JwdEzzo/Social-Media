package com.instragram.project.security.users;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import com.instragram.project.model.AppUser;
import com.instragram.project.repository.AppUserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

/**
 * The repository is a mock. The exception type matters more than usual here:
 * {@code JwtFilter} catches {@link UsernameNotFoundException} by name and turns
 * it into a 401, so any other type would surface as a 500.
 */
@ExtendWith(MockitoExtension.class)
class AppUserDetailsServiceTest {

	@Mock
	AppUserRepository appUserRepository;

	@InjectMocks
	AppUserDetailsService appUserDetailsService;

	private static AppUser user(String username, String password) {
		AppUser user = new AppUser();
		user.setId(1L);
		user.setUsername(username);
		user.setPassword(password);
		return user;
	}

	// The principal must wrap the loaded entity itself. JwtService reads the id
	// and token version from it, so a copy built from other fields could drop
	// them and every token would fail validation.
	@Test
	void loadUserByUsername_returnsPrincipalWrappingSameUser_whenUserExists() {
		// Arrange
		AppUser alice = user("alice_user", "hashed-password");
		when(appUserRepository.findByUsername("alice_user")).thenReturn(Optional.of(alice));

		// Act
		UserDetails details = appUserDetailsService.loadUserByUsername("alice_user");

		// Assert
		AppUserPrincipal principal = (AppUserPrincipal) details;
		assertSame(alice, principal.getAppUser());
		assertEquals("alice_user", principal.getUsername());
		assertEquals("hashed-password", principal.getPassword());
	}

	// A deleted user's old token reaches this path. Throwing NotFoundException or
	// a plain runtime exception instead would skip JwtFilter's catch and give a
	// 500 instead of the 401 that logs the frontend out.
	@Test
	void loadUserByUsername_throwsUsernameNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost_user")).thenReturn(Optional.empty());

		// Act
		UsernameNotFoundException ex = assertThrows(UsernameNotFoundException.class,
		      () -> appUserDetailsService.loadUserByUsername("ghost_user"));

		// Assert
		assertEquals("User 'ghost_user' not found", ex.getMessage());
	}
}
