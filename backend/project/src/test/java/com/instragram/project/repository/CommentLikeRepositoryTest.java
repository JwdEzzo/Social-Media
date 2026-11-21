package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentLike;
import java.sql.Timestamp;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

/**
 * Every method here is a hand-written @Query (even the ones named like derived queries), so all
 * of them are tested.
 *
 * <p>
 * Shared cast: alice and bob both like {@code comment}; alice also likes {@code otherComment}
 * (same post). carol likes nothing. Each test picks the pair it needs and relies on the others as
 * the rows that must not match.
 */
class CommentLikeRepositoryTest extends RepositoryTestBase {

	@Autowired
	private CommentLikeRepository repository;

	private AppUser alice;
	private AppUser bob;
	private AppUser carol;
	private Comment comment;
	private Comment otherComment;
	private CommentLike aliceOnComment;
	private CommentLike bobOnComment;
	private CommentLike aliceOnOther;

	private CommentLike commentLike(AppUser user, Comment c) {
		CommentLike l = new CommentLike();
		l.setAppUser(user);
		l.setComment(c);
		return em.persist(l);
	}

	@BeforeEach
	void buildCast() {
		alice = user("alice001");
		bob = user("bob00001");
		carol = user("carol001");
		var post = post(alice, "first");
		comment = comment(bob, post);
		otherComment = comment(bob, post);
		aliceOnComment = commentLike(alice, comment);
		bobOnComment = commentLike(bob, comment);
		aliceOnOther = commentLike(alice, otherComment);
		flushAndClear();
	}

	private static Set<Long> ids(Iterable<CommentLike> likes) {
		return StreamSupport.stream(likes.spliterator(), false)
		                    .map(CommentLike::getId)
		                    .collect(Collectors.toSet());
	}

	private long likeCount(AppUser user, Comment c) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM comment_likes WHERE app_user_id = ? AND comment_id = ?",
		      Long.class, user.getId(), c.getId());
	}

	// ---- reads ----

	// Finds the one like for that pair; carol (who never liked it) gets empty. Catches a WHERE
	// missing the user half, which would return bob's like for carol.
	@Test
	void findByAppUserAndComment_findsOnlyThatPair() {
		// Act + Assert (cast from buildCast)
		assertEquals(aliceOnComment.getId(), repository.findByAppUserAndComment(alice, comment)
		                                               .orElseThrow()
		                                               .getId());
		assertTrue(repository.findByAppUserAndComment(carol, comment)
		                     .isEmpty());
	}

	// All likes of one comment, not of its post: alice's like on otherComment must be absent.
	@Test
	void findByComment_returnsOnlyThatCommentsLikes() {
		// Act + Assert (cast from buildCast)
		assertEquals(Set.of(aliceOnComment.getId(), bobOnComment.getId()), ids(repository.findByComment(comment)));
	}

	// One user's likes across comments. Page size 1 forces the custom countQuery to run, so a
	// count without the user filter (3 instead of 2) shows up here.
	@Test
	void findByAppUser_returnsOnlyThatUsersLikes_withMatchingTotal() {
		// Act
		Page<CommentLike> all = repository.findByAppUser(alice, PageRequest.of(0, 20));
		Page<CommentLike> firstOfOne = repository.findByAppUser(alice, PageRequest.of(0, 1));

		// Assert
		assertEquals(Set.of(aliceOnComment.getId(), aliceOnOther.getId()), ids(all));
		assertEquals(2, firstOfOne.getTotalElements());
	}

	// The like counter under a comment: only that comment's likes, and 0 for an unliked one.
	@Test
	void countByComment_countsOnlyThatComment() {
		// Arrange
		Comment unliked = comment(carol, em.find(Comment.class, comment.getId())
		                                   .getPost());
		flushAndClear();

		// Act + Assert
		assertEquals(2, repository.countByComment(comment));
		assertEquals(1, repository.countByComment(otherComment));
		assertEquals(0, repository.countByComment(unliked));
	}

	// The "did I like it" flag. The CASE WHEN COUNT form must give false (not null or an
	// exception) when nothing matches, for both a stranger and the same user on another comment.
	@Test
	void existsByAppUserAndComment_isTrueOnlyForThatPair() {
		// Act + Assert (cast from buildCast)
		assertTrue(repository.existsByAppUserAndComment(alice, comment));
		assertFalse(repository.existsByAppUserAndComment(carol, comment));
		assertFalse(repository.existsByAppUserAndComment(bob, otherComment));
	}

	// ---- deleteByAppUserAndComment ----

	// Unlike removes exactly that like (1). bob's like on the same comment and alice's on the
	// other comment must survive.
	@Test
	void deleteByAppUserAndComment_deletesOnlyThatLike() {
		// Act
		int deleted = repository.deleteByAppUserAndComment(alice, comment);

		// Assert
		assertEquals(1, deleted);
		assertEquals(0, likeCount(alice, comment));
		assertEquals(1, likeCount(bob, comment));
		assertEquals(1, likeCount(alice, otherComment));
	}

	// Already unliked: 0, which the service reads as "nothing to undo".
	@Test
	void deleteByAppUserAndComment_returnsZero_whenNotLiked() {
		// Act + Assert (cast from buildCast)
		assertEquals(0, repository.deleteByAppUserAndComment(carol, comment));
	}

	// ---- insertIfAbsent ----

	// Native SQL skips @PrePersist, so the INSERT must set created_at itself; nothing else would
	// fill it. Catches the column being dropped from the INSERT.
	@Test
	void insertIfAbsent_insertsWithCreatedAt_whenNotLikedYet() {
		// Act
		int inserted = repository.insertIfAbsent(carol.getId(), comment.getId());

		// Assert
		assertEquals(1, inserted);
		Timestamp createdAt = jdbc.queryForObject(
		      "SELECT created_at FROM comment_likes WHERE app_user_id = ? AND comment_id = ?", Timestamp.class,
		      carol.getId(), comment.getId());
		assertNotNull(createdAt);
	}

	/*
	 * Second like of the same comment: 0 and no exception. The count right after runs in the same
	 * transaction: a plain INSERT hitting uq_comment_like would have aborted it, and this query
	 * would then fail.
	 */
	@Test
	void insertIfAbsent_returnsZeroAndKeepsTransactionUsable_whenAlreadyLiked() {
		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), comment.getId());

		// Assert
		assertEquals(0, inserted);
		assertEquals(2, repository.countByComment(comment));
	}
}
