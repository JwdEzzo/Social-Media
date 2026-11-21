package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import java.sql.Timestamp;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Not tested (plain derived): {@code findByAppUserAndPost}, {@code findByPost},
 * {@code findByAppUser}, {@code countByPost}, {@code existsByAppUserAndPost}.
 */
class PostSaveRepositoryTest extends RepositoryTestBase {

	@Autowired
	private PostSaveRepository repository;

	private long saveCount(AppUser user, Post post) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM post_saves WHERE app_user_id = ? AND post_id = ?", Long.class,
		      user.getId(), post.getId());
	}

	private long saveCountOnPost(Post post) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM post_saves WHERE post_id = ?", Long.class, post.getId());
	}

	// ---- insertIfAbsent ----

	/*
	 * Native SQL skips PostSave's @PrePersist, so the INSERT sets created_at itself. The saved-posts
	 * tab sorts on the save's created_at, so a null would misplace the post (Postgres sorts NULLs
	 * first in DESC order).
	 */
	@Test
	void insertIfAbsent_insertsWithCreatedAt_whenNotSavedYet() {
		// Arrange
		AppUser alice = user("alice001");
		Post post = post(alice, "first");
		flushAndClear();

		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), post.getId());

		// Assert
		assertEquals(1, inserted);
		Timestamp createdAt = jdbc.queryForObject(
		      "SELECT created_at FROM post_saves WHERE app_user_id = ? AND post_id = ?", Timestamp.class, alice.getId(),
		      post.getId());
		assertNotNull(createdAt);
	}

	/*
	 * A double-tap on the bookmark: the second insert returns 0 instead of throwing. The count after
	 * it is the aborted-transaction check: a plain INSERT hitting uq_post_save would make Postgres
	 * reject every later statement in the same transaction.
	 */
	@Test
	void insertIfAbsent_returnsZeroAndKeepsTransactionUsable_whenAlreadySaved() {
		// Arrange
		AppUser alice = user("alice001");
		Post post = post(alice, "first");
		save(alice, post);
		flushAndClear();

		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), post.getId());

		// Assert
		assertEquals(0, inserted);
		assertEquals(1, saveCountOnPost(post));
	}

	// ---- deleteByAppUserAndPost ----

	// Unsave removes exactly that user's save of that post. Catches a WHERE missing either half:
	// bob's save of the post and alice's save of another post must survive.
	@Test
	void deleteByAppUserAndPost_deletesOnlyThatSave() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		Post post = post(alice, "first");
		Post otherPost = post(alice, "second");
		save(alice, post);
		save(bob, post);
		save(alice, otherPost);
		flushAndClear();

		// Act
		int deleted = repository.deleteByAppUserAndPost(alice, post);

		// Assert
		assertEquals(1, deleted);
		assertEquals(0, saveCount(alice, post));
		assertEquals(1, saveCount(bob, post));
		assertEquals(1, saveCount(alice, otherPost));
	}

	// A second unsave (double-tap, or two tabs) finds nothing and reports 0, which the service
	// reads as "already unsaved".
	@Test
	void deleteByAppUserAndPost_returnsZero_whenNotSaved() {
		// Arrange
		AppUser alice = user("alice001");
		Post post = post(alice, "first");
		flushAndClear();

		// Act
		int deleted = repository.deleteByAppUserAndPost(alice, post);

		// Assert
		assertEquals(0, deleted);
	}
}
