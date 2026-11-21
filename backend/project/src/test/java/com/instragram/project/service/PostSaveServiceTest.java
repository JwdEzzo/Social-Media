package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostSave;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.repository.PostSaveRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

/**
 * Every collaborator is a mock; the privacy rule itself is
 * {@link FollowService#requireCanView}, tested in {@code FollowServiceTest}.
 * <p>
 * toggleSave works like toggleLike: {@code deleteByAppUserAndPost} returns how
 * many saves it removed, and only a 0 leads to the access check and
 * {@code insertIfAbsent} ({@code ON CONFLICT DO NOTHING}). Saves send no
 * notification, so a lost insert race has no visible effect to test.
 * <p>
 * The cast: ali (id 1) owns post 10, bob (id 2) saves it.
 */
@ExtendWith(MockitoExtension.class)
class PostSaveServiceTest {

	@Mock
	PostSaveRepository postSaveRepository;
	@Mock
	AppUserRepository appUserRepository;
	@Mock
	PostRepository postRepository;
	@Mock
	FollowService followService;

	@InjectMocks
	PostSaveService postSaveService;

	private AppUser ali;
	private AppUser bob;
	private Post alisPost;

	@BeforeEach
	void setUp() {
		ali = user(1L, "ali");
		bob = user(2L, "bob");
		alisPost = new Post();
		alisPost.setId(10L);
		alisPost.setAppUser(ali);
	}

	private static AppUser user(Long id, String username) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setUsername(username);
		return user;
	}

	private void bobAndAlisPostExist() {
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
	}

	// ---------------------------------------------------------------- toggle

	// A removed row means it was saved, and that's the whole unsave. No
	// privacy check on this path: someone who lost access may still clear the
	// post from their saved list, so followService must not even be asked.
	@Test
	void toggleSave_unsaves_whenAlreadySaved() {
		// Arrange
		bobAndAlisPostExist();
		when(postSaveRepository.deleteByAppUserAndPost(bob, alisPost)).thenReturn(1);

		// Act
		postSaveService.toggleSave("bob", 10L);

		// Assert
		verify(postSaveRepository, never()).insertIfAbsent(anyLong(), anyLong());
		verifyNoInteractions(followService);
	}

	// Nothing deleted means not saved yet: check access, then insert bob's id
	// and the post id. The check has to come first or a refused save would
	// already be stored.
	@Test
	void toggleSave_checksAccessThenSaves_whenNotSaved() {
		// Arrange
		bobAndAlisPostExist();
		when(postSaveRepository.deleteByAppUserAndPost(bob, alisPost)).thenReturn(0);

		// Act
		postSaveService.toggleSave("bob", 10L);

		// Assert
		InOrder order = inOrder(followService, postSaveRepository);
		order.verify(followService).requireCanView("bob", ali);
		order.verify(postSaveRepository).insertIfAbsent(2L, 10L);
	}

	// A private account's posts can't be saved by non-followers.
	@Test
	void toggleSave_insertsNothing_whenViewerCannotSeePost() {
		// Arrange
		bobAndAlisPostExist();
		when(postSaveRepository.deleteByAppUserAndPost(bob, alisPost)).thenReturn(0);
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("bob", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> postSaveService.toggleSave("bob", 10L));

		// Assert
		verify(postSaveRepository, never()).insertIfAbsent(anyLong(), anyLong());
	}

	@Test
	void toggleSave_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postSaveService.toggleSave("ghost", 10L));

		// Assert
		verifyNoInteractions(postSaveRepository, followService);
	}

	@Test
	void toggleSave_throwsNotFound_whenPostMissing() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postSaveService.toggleSave("bob", 99L));

		// Assert
		verifyNoInteractions(postSaveRepository, followService);
	}

	// ---------------------------------------------------------------- count

	@Test
	void getSaveCount_returnsRepositoryCount_whenViewerCanSeePost() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		when(postSaveRepository.countByPost(alisPost)).thenReturn(4L);

		// Act
		Long count = postSaveService.getSaveCount(10L, "bob");

		// Assert
		assertEquals(4L, count);
		verify(followService).requireCanView("bob", ali);
	}

	@Test
	void getSaveCount_throwsNotFound_whenPostMissing() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postSaveService.getSaveCount(99L, "bob"));

		// Assert
		verifyNoInteractions(followService, postSaveRepository);
	}

	// Save counts on a private account's posts are private too.
	@Test
	void getSaveCount_throwsForbidden_whenViewerCannotSeePost() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("bob", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> postSaveService.getSaveCount(10L, "bob"));

		// Assert
		verifyNoInteractions(postSaveRepository);
	}

	// ---------------------------------------------------------------- saves by user

	// Pass-through: the exact-argument stub proves bob's saves were asked for.
	@Test
	void getSavesByUser_returnsRepositoryPage() {
		// Arrange
		Pageable pageable = PageRequest.of(0, 10);
		Page<PostSave> page = new PageImpl<>(List.of(new PostSave()));
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postSaveRepository.findByAppUser(bob, pageable)).thenReturn(page);

		// Act
		Page<PostSave> result = postSaveService.getSavesByUser("bob", pageable);

		// Assert
		assertSame(page, result);
	}

	@Test
	void getSavesByUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postSaveService.getSavesByUser("ghost", PageRequest.of(0, 10)));

		// Assert
		verifyNoInteractions(postSaveRepository);
	}

	// ---------------------------------------------------------------- is saved

	// The answer is about the caller's own save, so there is no privacy check;
	// the exact-argument stub proves it asks about bob and post 10.
	@Test
	void isSavedByUser_returnsRepositoryAnswer() {
		// Arrange
		bobAndAlisPostExist();
		when(postSaveRepository.existsByAppUserAndPost(bob, alisPost)).thenReturn(true);

		// Act
		boolean saved = postSaveService.isSavedByUser("bob", 10L);

		// Assert
		assertTrue(saved);
	}

	@Test
	void isSavedByUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postSaveService.isSavedByUser("ghost", 10L));

		// Assert
		verifyNoInteractions(postRepository, postSaveRepository);
	}

	@Test
	void isSavedByUser_throwsNotFound_whenPostMissing() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postSaveService.isSavedByUser("bob", 99L));

		// Assert
		verifyNoInteractions(postSaveRepository);
	}
}
