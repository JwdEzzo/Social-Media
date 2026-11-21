package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * {@code findByUsername}, {@code findByEmail}, {@code existsByUsername} and {@code existsByEmail}
 * are plain derived lookups and are not tested here.
 */
class AppUserRepositoryTest extends RepositoryTestBase {

	@Autowired
	private AppUserRepository repository;

	private static final PageRequest FIRST_PAGE_BY_NAME = PageRequest.of(0, 20, Sort.by("username"));

	private static List<String> usernames(Page<AppUser> page) {
		return page.map(AppUser::getUsername)
		           .getContent();
	}

	// ---- findByUsernameContaining (search) ----

	// The search is meant to ignore case on both sides. Catches a dropped LOWER() on either the
	// column or the term (typing "LI" would then miss "alice001").
	@Test
	void findByUsernameContaining_matchesIgnoringCase_whenTermHasOtherCase() {
		// Arrange
		user("alice001");
		user("OLIVIA01");
		user("bob00001");
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findByUsernameContaining("Li", FIRST_PAGE_BY_NAME);

		// Assert: a set, because mixed-case sort order depends on the database collation
		assertEquals(Set.of("OLIVIA01", "alice001"), Set.copyOf(usernames(result)));
	}

	// Catches a lost escape(): an unescaped "%" would become LIKE '%%%' and match every user.
	@Test
	void findByUsernameContaining_returnsEmpty_whenTermIsPercent() {
		// Arrange
		user("alice001");
		user("bob00001");
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findByUsernameContaining("%", FIRST_PAGE_BY_NAME);

		// Assert
		assertEquals(0, result.getTotalElements());
	}

	/*
	 * "_" is both a legal username character (SignUpRequest's pattern allows it) and LIKE's
	 * one-character wildcard. Unescaped, "i_c" would also match "alixce01". This one is realistic,
	 * unlike "%": people do search for names with underscores.
	 */
	@Test
	void findByUsernameContaining_matchesUnderscoreLiterally_whenTermHasUnderscore() {
		// Arrange
		user("ali_ce01");
		user("alixce01");
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findByUsernameContaining("i_c", FIRST_PAGE_BY_NAME);

		// Assert
		assertEquals(List.of("ali_ce01"), usernames(result));
	}

	// The custom countQuery must use the same filter as the main query. Catches a count that
	// drifts (e.g. counts every user), which shows as extra empty pages in the search results.
	@Test
	void findByUsernameContaining_countsOnlyMatches_whenResultSpansPages() {
		// Arrange
		user("anna0001");
		user("anna0002");
		user("anna0003");
		user("bob00001");
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findByUsernameContaining("anna", PageRequest.of(0, 2, Sort.by("username")));

		// Assert
		assertEquals(List.of("anna0001", "anna0002"), usernames(result));
		assertEquals(3, result.getTotalElements());
		assertEquals(2, result.getTotalPages());
	}

	// ---- findByUsernameNot (the "suggested users" list) ----

	// The caller never sees themselves, and the page total excludes them too. Catches the
	// condition being dropped or inverted.
	@Test
	void findByUsernameNot_excludesOnlyThatUser() {
		// Arrange
		user("alice001");
		user("bob00001");
		user("carol001");
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findByUsernameNot("bob00001", FIRST_PAGE_BY_NAME);

		// Assert
		assertEquals(List.of("alice001", "carol001"), usernames(result));
		assertEquals(2, result.getTotalElements());
	}

	// ---- constraints AppUserService relies on ----

	/*
	 * signUp and updateCredentials use saveAndFlush and turn a unique violation into a 409 by
	 * checking SqlErrors.isUniqueViolation, which reads the SQLState of the most specific cause.
	 * This proves that against the real driver: the exception Spring throws is a
	 * DataIntegrityViolationException, and its root is a SQLException with 23505. If Hibernate or
	 * the driver wrapped it differently, the service would rethrow and the client would get a 500.
	 *
	 * saveAndFlush (not em.persist) because the repository proxy is what translates the Hibernate
	 * exception into Spring's hierarchy.
	 */
	@Test
	void saveAndFlush_throwsUniqueViolation_whenUsernameTaken() {
		// Arrange
		user("alice001");
		flushAndClear();
		AppUser duplicate = new AppUser();
		duplicate.setUsername("alice001");
		duplicate.setEmail("other@test.local"); // different email, so only the username collides
		duplicate.setPassword("password");

		// Act
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
		      () -> repository.saveAndFlush(duplicate));

		// Assert
		SQLException root = assertInstanceOf(SQLException.class, NestedExceptionUtils.getMostSpecificCause(e));
		assertEquals("23505", root.getSQLState());
	}

	// Same as above for the email column, which sign-up also reports as "already taken".
	@Test
	void saveAndFlush_throwsUniqueViolation_whenEmailTaken() {
		// Arrange
		AppUser alice = user("alice001");
		flushAndClear();
		AppUser duplicate = new AppUser();
		duplicate.setUsername("alice002");
		duplicate.setEmail(alice.getEmail());
		duplicate.setPassword("password");

		// Act
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
		      () -> repository.saveAndFlush(duplicate));

		// Assert
		SQLException root = assertInstanceOf(SQLException.class, NestedExceptionUtils.getMostSpecificCause(e));
		assertEquals("23505", root.getSQLState());
		assertTrue(root.getMessage()
		               .contains("email"),
		      root.getMessage());
	}
}
