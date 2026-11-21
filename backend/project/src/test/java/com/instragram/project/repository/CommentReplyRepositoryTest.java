package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.Post;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Not tested: {@code findByCommentId} (plain derived, paged by Spring Data). */
class CommentReplyRepositoryTest extends RepositoryTestBase {

	@Autowired
	private CommentReplyRepository repository;

	// The "View N replies" count. Catches counting by post instead of by comment: the reply to
	// the other comment on the same post must not be counted.
	@Test
	void countByCommentId_countsOnlyThatCommentsReplies() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		Post post = post(alice, "first");
		Comment comment = comment(alice, post);
		Comment otherComment = comment(bob, post);
		reply(bob, comment);
		reply(alice, comment);
		reply(alice, otherComment);
		flushAndClear();

		// Act
		long count = repository.countByCommentId(comment.getId());

		// Assert
		assertEquals(2, count);
	}

	// A comment with no replies counts 0.
	@Test
	void countByCommentId_returnsZero_whenNoReplies() {
		// Arrange
		AppUser alice = user("alice001");
		Comment comment = comment(alice, post(alice, "first"));
		flushAndClear();

		// Act
		long count = repository.countByCommentId(comment.getId());

		// Assert
		assertEquals(0, count);
	}
}
