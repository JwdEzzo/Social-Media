package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.ProfilePicture;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * {@code findByAppUserId} returns an Optional, and AppUserService's upload path is "find the
 * picture or make a new one, then save". Both rely on the unique {@code app_user_id} column (one
 * picture per user), tested here alongside the lookup.
 *
 * <p>
 * Not tested: {@code findByAppUserUsername}, {@code deleteByAppUserUsername},
 * {@code deleteByAppUserId} (plain derived, and nothing calls them).
 */
class ProfilePictureRepositoryTest extends RepositoryTestBase {

	@Autowired
	private ProfilePictureRepository repository;

	private ProfilePicture picture(AppUser user) {
		ProfilePicture p = new ProfilePicture();
		p.setAppUser(user);
		p.setImageData(new byte[]{1}); // NOT NULL
		return p;
	}

	// The picture is found by its user; a user without one gives empty (the service then serves
	// the default avatar).
	@Test
	void findByAppUserId_findsThatUsersPicture_andEmptyWithoutOne() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		ProfilePicture alices = em.persist(picture(alice));
		flushAndClear();

		// Act + Assert
		assertEquals(alices.getId(), repository.findByAppUserId(alice.getId())
		                                       .orElseThrow()
		                                       .getId());
		assertTrue(repository.findByAppUserId(bob.getId())
		                     .isEmpty());
	}

	// A second picture for the same user is rejected (23505). Without the constraint,
	// findByAppUserId would throw IncorrectResultSizeDataAccessException for that user.
	@Test
	void saveAndFlush_throwsUniqueViolation_whenUserAlreadyHasPicture() {
		// Arrange
		AppUser alice = user("alice001");
		em.persist(picture(alice));
		em.flush();

		// Act
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
		      () -> repository.saveAndFlush(picture(alice)));

		// Assert
		SQLException root = assertInstanceOf(SQLException.class, NestedExceptionUtils.getMostSpecificCause(e));
		assertEquals("23505", root.getSQLState());
	}

	// Deleting an account removes its picture in the database (@OnDelete). AppUserService deletes
	// only the user, so without the cascade the delete would fail on the foreign key.
	@Test
	void pictureIsDeleted_whenUserDeleted() {
		// Arrange
		AppUser alice = user("alice001");
		em.persist(picture(alice));
		flushAndClear();

		// Act
		em.remove(em.find(AppUser.class, alice.getId()));
		em.flush();

		// Assert
		assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM profile_pictures WHERE app_user_id = ?", Long.class,
		      alice.getId()));
	}
}
