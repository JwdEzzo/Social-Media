package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostImage;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * {@code findByPostId} returns an Optional, and PostService's update path is "find the image or
 * make a new one, then save". Both are only correct while a post has at most one image, which the
 * unique {@code post_id} column guarantees; that constraint is tested here alongside the lookup.
 */
class PostImageRepositoryTest extends RepositoryTestBase {

	@Autowired
	private PostImageRepository repository;

	private PostImage image(Post post, byte[] data) {
		PostImage i = new PostImage();
		i.setPost(post);
		i.setImageData(data); // NOT NULL
		return i;
	}

	// The image is found by its post, and a post without one gives empty (the service then
	// creates a new image instead of failing).
	@Test
	void findByPostId_findsThatPostsImage_andEmptyWithoutOne() {
		// Arrange
		AppUser alice = user("alice001");
		Post withImage = post(alice, "first");
		Post withoutImage = post(alice, "second");
		PostImage saved = em.persist(image(withImage, new byte[]{1, 2, 3}));
		flushAndClear();

		// Act
		PostImage found = repository.findByPostId(withImage.getId())
		                            .orElseThrow();

		// Assert
		assertEquals(saved.getId(), found.getId());
		assertArrayEquals(new byte[]{1, 2, 3}, found.getImageData());
		assertTrue(repository.findByPostId(withoutImage.getId())
		                     .isEmpty());
	}

	/*
	 * A second image for the same post is rejected with a unique violation (23505). Without the
	 * constraint the row would be stored, and findByPostId would then throw
	 * IncorrectResultSizeDataAccessException for that post on every read.
	 */
	@Test
	void saveAndFlush_throwsUniqueViolation_whenPostAlreadyHasImage() {
		// Arrange
		Post post = post(user("alice001"), "first");
		em.persist(image(post, new byte[]{1}));
		em.flush();

		// Act
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
		      () -> repository.saveAndFlush(image(post, new byte[]{2})));

		// Assert
		SQLException root = assertInstanceOf(SQLException.class, NestedExceptionUtils.getMostSpecificCause(e));
		assertEquals("23505", root.getSQLState());
	}

	// Deleting a post removes its image in the database (@OnDelete). PostService deletes only the
	// post, so without the cascade the delete would fail on the post_images foreign key.
	@Test
	void imageIsDeleted_whenPostDeleted() {
		// Arrange
		Post post = post(user("alice001"), "first");
		em.persist(image(post, new byte[]{1}));
		flushAndClear();

		// Act
		em.remove(em.find(Post.class, post.getId()));
		em.flush();

		// Assert
		assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM post_images WHERE post_id = ?", Long.class,
		      post.getId()));
	}
}
