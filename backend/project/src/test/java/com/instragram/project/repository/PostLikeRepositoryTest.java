package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostLike;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

/**
 * Not tested (plain derived): {@code findByAppUserAndPost}, {@code findByPost},
 * {@code findByAppUser}, {@code countByPost}, {@code existsByAppUserAndPost}.
 */
class PostLikeRepositoryTest extends RepositoryTestBase {

	@Autowired
	private PostLikeRepository repository;

	private long likeCount(AppUser user, Post post) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM post_likes WHERE app_user_id = ? AND post_id = ?", Long.class,
		      user.getId(), post.getId());
	}

	private long likeCountOnPost(Post post) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM post_likes WHERE post_id = ?", Long.class, post.getId());
	}

	// ---- insertIfAbsent ----

	/*
	 * Native SQL skips PostLike's @PrePersist, so the INSERT sets created_at itself. The likers
	 * list sorts on it, and the liked-posts tab sorts on it too, so a null would put the like in
	 * the wrong place (Postgres sorts NULLs first in DESC order).
	 */
	@Test
	void insertIfAbsent_insertsWithCreatedAt_whenNotLikedYet() {
		// Arrange
		AppUser alice = user("alice001");
		Post post = post(alice, "first");
		flushAndClear();

		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), post.getId());

		// Assert
		assertEquals(1, inserted);
		Timestamp createdAt = jdbc.queryForObject(
		      "SELECT created_at FROM post_likes WHERE app_user_id = ? AND post_id = ?", Timestamp.class, alice.getId(),
		      post.getId());
		assertNotNull(createdAt);
	}

	/*
	 * A double-tap on the heart: the second insert returns 0 instead of throwing. The count after
	 * it is the aborted-transaction check: a plain INSERT hitting the unique constraint would make
	 * Postgres reject every later statement in the same transaction.
	 */
	@Test
	void insertIfAbsent_returnsZeroAndKeepsTransactionUsable_whenAlreadyLiked() {
		// Arrange
		AppUser alice = user("alice001");
		Post post = post(alice, "first");
		like(alice, post);
		flushAndClear();

		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), post.getId());

		// Assert
		assertEquals(0, inserted);
		assertEquals(1, likeCountOnPost(post));
	}

	/*
	 * post_likes ids come from post_likes_seq. Hibernate takes them in pooled blocks of 50 for
	 * em.persist, while the native insert calls nextval directly. This mixes the two in one session
	 * (Hibernate, native, Hibernate again from its cached block) and flushes; a collision would fail
	 * with a primary-key violation. Catches the sequence name in the query drifting from what
	 * Hibernate generates, or the two sharing ids.
	 */
	@Test
	void insertIfAbsent_doesNotCollideWithHibernateIds_whenMixedInOneSession() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		Post post = post(alice, "first");
		like(alice, post);
		em.flush();

		// Act
		int inserted = repository.insertIfAbsent(bob.getId(), post.getId());
		like(carol, post);
		em.flush();

		// Assert
		assertEquals(1, inserted);
		assertEquals(3, likeCountOnPost(post));
		assertEquals(3L, jdbc.queryForObject("SELECT COUNT(DISTINCT id) FROM post_likes WHERE post_id = ?", Long.class,
		      post.getId()));
	}

	// ---- deleteByAppUserAndPost ----

	// Unlike removes exactly that user's like on that post. Catches a WHERE missing either half:
	// bob's like on the post and alice's like on another post must survive.
	@Test
	void deleteByAppUserAndPost_deletesOnlyThatLike() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		Post post = post(alice, "first");
		Post otherPost = post(alice, "second");
		like(alice, post);
		like(bob, post);
		like(alice, otherPost);
		flushAndClear();

		// Act
		int deleted = repository.deleteByAppUserAndPost(alice, post);

		// Assert
		assertEquals(1, deleted);
		assertEquals(0, likeCount(alice, post));
		assertEquals(1, likeCount(bob, post));
		assertEquals(1, likeCount(alice, otherPost));
	}

	// A second unlike (double-tap, or two tabs) finds nothing and reports 0, which the service
	// reads as "already unliked".
	@Test
	void deleteByAppUserAndPost_returnsZero_whenNotLiked() {
		// Arrange
		AppUser alice = user("alice001");
		Post post = post(alice, "first");
		flushAndClear();

		// Act
		int deleted = repository.deleteByAppUserAndPost(alice, post);

		// Assert
		assertEquals(0, deleted);
	}

	// ---- findLikersByPostId ----

	/*
	 * "Most recent like first". The likes are persisted in an order different from their
	 * timestamps, so insertion order (or id order) cannot accidentally produce the expected list.
	 * dave liked a different post and must not appear. createdAt is set after persist because
	 * @PrePersist overwrites it.
	 */
	@Test
	void findLikersByPostId_returnsThatPostsLikers_mostRecentFirst() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		AppUser dave = user("dave0001");
		Post post = post(alice, "first");
		Post otherPost = post(alice, "second");
		PostLike bobLike = like(bob, post);
		PostLike carolLike = like(carol, post);
		PostLike aliceLike = like(alice, post);
		like(dave, otherPost);
		bobLike.setCreatedAt(LocalDateTime.of(2026, 3, 1, 0, 0));
		carolLike.setCreatedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
		aliceLike.setCreatedAt(LocalDateTime.of(2026, 2, 1, 0, 0));
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findLikersByPostId(post.getId(), PageRequest.of(0, 20));

		// Assert
		assertEquals(List.of("bob00001", "alice001", "carol001"), result.map(AppUser::getUsername)
		                                                                .getContent());
	}

	// No countQuery is given, so Spring Data derives one from "SELECT pl.appUser ... ORDER BY".
	// Page size 1 forces it to run. Catches a derived count that is wrong or fails to build.
	@Test
	void findLikersByPostId_countsAllLikers_whenResultSpansPages() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		Post post = post(alice, "first");
		Post otherPost = post(alice, "second");
		like(alice, post);
		like(bob, post);
		like(carol, otherPost);
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findLikersByPostId(post.getId(), PageRequest.of(0, 1));

		// Assert
		assertEquals(1, result.getContent()
		                      .size());
		assertEquals(2, result.getTotalElements());
	}

	// A post nobody liked gives an empty page.
	@Test
	void findLikersByPostId_returnsEmpty_whenNoLikes() {
		// Arrange
		Post post = post(user("alice001"), "first");
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findLikersByPostId(post.getId(), PageRequest.of(0, 20));

		// Assert
		assertTrue(result.isEmpty());
	}
}
