package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Not tested: {@code findByPostId} (plain derived, paged by Spring Data). */
class CommentRepositoryTest extends RepositoryTestBase {

	@Autowired
	private CommentRepository repository;

	// The comment count under a post. Catches the WHERE being dropped or pointed at the wrong
	// column: the other post's comment must not be counted.
	@Test
	void countByPostId_countsOnlyThatPostsComments() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		Post post = post(alice, "first");
		Post otherPost = post(alice, "second");
		comment(alice, post);
		comment(bob, post);
		comment(bob, otherPost);
		flushAndClear();

		// Act
		long count = repository.countByPostId(post.getId());

		// Assert
		assertEquals(2, count);
	}

	// A post with no comments counts 0 (COUNT never returns null, so the long return is safe).
	@Test
	void countByPostId_returnsZero_whenNoComments() {
		// Arrange
		Post post = post(user("alice001"), "first");
		flushAndClear();

		// Act
		long count = repository.countByPostId(post.getId());

		// Assert
		assertEquals(0, count);
	}
}
