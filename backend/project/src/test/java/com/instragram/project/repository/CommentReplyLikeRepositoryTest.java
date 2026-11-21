package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.CommentReplyLike;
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
 * Shared cast: alice and bob both like {@code reply}; alice also likes {@code otherReply}, a
 * sibling under the same comment, so a query that matched through the parent comment would mix
 * the two up. carol likes nothing. Each test picks the pair it needs and relies on the others as
 * the rows that must not match.
 */
class CommentReplyLikeRepositoryTest extends RepositoryTestBase {

	@Autowired
	private CommentReplyLikeRepository repository;

	private AppUser alice;
	private AppUser bob;
	private AppUser carol;
	private CommentReply reply;
	private CommentReply otherReply;
	private CommentReplyLike aliceOnReply;
	private CommentReplyLike bobOnReply;
	private CommentReplyLike aliceOnOther;

	private CommentReplyLike replyLike(AppUser user, CommentReply r) {
		CommentReplyLike l = new CommentReplyLike();
		l.setAppUser(user);
		l.setCommentReply(r);
		return em.persist(l);
	}

	@BeforeEach
	void buildCast() {
		alice = user("alice001");
		bob = user("bob00001");
		carol = user("carol001");
		var comment = comment(bob, post(alice, "first"));
		reply = reply(bob, comment);
		otherReply = reply(bob, comment);
		aliceOnReply = replyLike(alice, reply);
		bobOnReply = replyLike(bob, reply);
		aliceOnOther = replyLike(alice, otherReply);
		flushAndClear();
	}

	private static Set<Long> ids(Iterable<CommentReplyLike> likes) {
		return StreamSupport.stream(likes.spliterator(), false)
		                    .map(CommentReplyLike::getId)
		                    .collect(Collectors.toSet());
	}

	private long likeCount(AppUser user, CommentReply r) {
		return jdbc.queryForObject(
		      "SELECT COUNT(*) FROM comment_reply_likes WHERE app_user_id = ? AND comment_reply_id = ?", Long.class,
		      user.getId(), r.getId());
	}

	// ---- reads ----

	// Finds the one like for that pair; carol (who never liked it) gets empty. Catches a WHERE
	// missing the user half, which would return bob's like for carol.
	@Test
	void findByAppUserAndCommentReply_findsOnlyThatPair() {
		// Act + Assert (cast from buildCast)
		assertEquals(aliceOnReply.getId(), repository.findByAppUserAndCommentReply(alice, reply)
		                                             .orElseThrow()
		                                             .getId());
		assertTrue(repository.findByAppUserAndCommentReply(carol, reply)
		                     .isEmpty());
	}

	// All likes of one reply, not of its sibling: alice's like on otherReply must be absent.
	@Test
	void findByCommentReply_returnsOnlyThatRepliesLikes() {
		// Act + Assert (cast from buildCast)
		assertEquals(Set.of(aliceOnReply.getId(), bobOnReply.getId()), ids(repository.findByCommentReply(reply)));
	}

	// One user's likes across replies. Page size 1 forces the custom countQuery to run, so a
	// count without the user filter (3 instead of 2) shows up here.
	@Test
	void findByAppUser_returnsOnlyThatUsersLikes_withMatchingTotal() {
		// Act
		Page<CommentReplyLike> all = repository.findByAppUser(alice, PageRequest.of(0, 20));
		Page<CommentReplyLike> firstOfOne = repository.findByAppUser(alice, PageRequest.of(0, 1));

		// Assert
		assertEquals(Set.of(aliceOnReply.getId(), aliceOnOther.getId()), ids(all));
		assertEquals(2, firstOfOne.getTotalElements());
	}

	// The like counter under a reply: only that reply's likes, and 0 for an unliked one.
	@Test
	void countByCommentReply_countsOnlyThatReply() {
		// Arrange
		CommentReply unliked = reply(carol, em.find(CommentReply.class, reply.getId())
		                                      .getComment());
		flushAndClear();

		// Act + Assert
		assertEquals(2, repository.countByCommentReply(reply));
		assertEquals(1, repository.countByCommentReply(otherReply));
		assertEquals(0, repository.countByCommentReply(unliked));
	}

	// The "did I like it" flag. The CASE WHEN COUNT form must give false (not null or an
	// exception) when nothing matches, for both a stranger and the same user on another reply.
	@Test
	void existsByAppUserAndCommentReply_isTrueOnlyForThatPair() {
		// Act + Assert (cast from buildCast)
		assertTrue(repository.existsByAppUserAndCommentReply(alice, reply));
		assertFalse(repository.existsByAppUserAndCommentReply(carol, reply));
		assertFalse(repository.existsByAppUserAndCommentReply(bob, otherReply));
	}

	// ---- deleteByAppUserAndCommentReply ----

	// Unlike removes exactly that like (1). bob's like on the same reply and alice's on the
	// sibling reply must survive.
	@Test
	void deleteByAppUserAndCommentReply_deletesOnlyThatLike() {
		// Act
		int deleted = repository.deleteByAppUserAndCommentReply(alice, reply);

		// Assert
		assertEquals(1, deleted);
		assertEquals(0, likeCount(alice, reply));
		assertEquals(1, likeCount(bob, reply));
		assertEquals(1, likeCount(alice, otherReply));
	}

	// Already unliked: 0, which the service reads as "nothing to undo".
	@Test
	void deleteByAppUserAndCommentReply_returnsZero_whenNotLiked() {
		// Act + Assert (cast from buildCast)
		assertEquals(0, repository.deleteByAppUserAndCommentReply(carol, reply));
	}

	// ---- insertIfAbsent ----

	// Native SQL skips @PrePersist, so the INSERT must set created_at itself; nothing else would
	// fill it. Catches the column being dropped from the INSERT.
	@Test
	void insertIfAbsent_insertsWithCreatedAt_whenNotLikedYet() {
		// Act
		int inserted = repository.insertIfAbsent(carol.getId(), reply.getId());

		// Assert
		assertEquals(1, inserted);
		Timestamp createdAt = jdbc.queryForObject(
		      "SELECT created_at FROM comment_reply_likes WHERE app_user_id = ? AND comment_reply_id = ?",
		      Timestamp.class, carol.getId(), reply.getId());
		assertNotNull(createdAt);
	}

	/*
	 * Second like of the same reply: 0 and no exception. The count right after runs in the same
	 * transaction: a plain INSERT hitting uq_comment_reply_like would have aborted it, and this
	 * query would then fail.
	 */
	@Test
	void insertIfAbsent_returnsZeroAndKeepsTransactionUsable_whenAlreadyLiked() {
		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), reply.getId());

		// Assert
		assertEquals(0, inserted);
		assertEquals(2, repository.countByCommentReply(reply));
	}
}
