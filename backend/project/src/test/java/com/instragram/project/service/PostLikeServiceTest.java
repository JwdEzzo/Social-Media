package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.enums.NotificationType;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostLike;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostLikeRepository;
import com.instragram.project.repository.PostRepository;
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
 * toggleLike decides like vs unlike from row counts, not from a prior exists
 * check: {@code deleteByAppUserAndPost} returns how many likes it removed and
 * {@code insertIfAbsent} ({@code ON CONFLICT DO NOTHING}) how many it added.
 * The tests set those counts to replay each outcome, including the ones only a
 * concurrent request can cause.
 * <p>
 * The cast: ali (id 1) owns post 10, bob (id 2) likes it.
 */
@ExtendWith(MockitoExtension.class)
class PostLikeServiceTest {

	@Mock
	PostLikeRepository postLikeRepository;
	@Mock
	AppUserRepository appUserRepository;
	@Mock
	PostRepository postRepository;
	@Mock
	NotificationService notificationService;
	@Mock
	FollowService followService;

	@InjectMocks
	PostLikeService postLikeService;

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

	// A removed row means it was liked: the like's notification goes with it,
	// addressed (recipient ali, sender bob) so no one else's is touched. No
	// privacy check on this path: someone who lost access may still take their
	// like back, so followService must not even be asked.
	@Test
	void toggleLike_unlikesAndDeletesNotification_whenAlreadyLiked() {
		// Arrange
		bobAndAlisPostExist();
		when(postLikeRepository.deleteByAppUserAndPost(bob, alisPost)).thenReturn(1);

		// Act
		postLikeService.toggleLike("bob", 10L);

		// Assert
		verify(notificationService).deleteEntityNotification(1L, 2L, NotificationType.POST_LIKE, 10L);
		verify(postLikeRepository, never()).insertIfAbsent(anyLong(), anyLong());
		verify(notificationService, never()).createNotification(any(), any(), any(), any());
		verifyNoInteractions(followService);
	}

	// Nothing deleted means not liked yet: check access, insert, notify ali.
	// The access check has to come before the insert or a refused like would
	// already be stored.
	@Test
	void toggleLike_likesAndNotifiesPostOwner_whenNotLiked() {
		// Arrange
		bobAndAlisPostExist();
		when(postLikeRepository.deleteByAppUserAndPost(bob, alisPost)).thenReturn(0);
		when(postLikeRepository.insertIfAbsent(2L, 10L)).thenReturn(1);

		// Act
		postLikeService.toggleLike("bob", 10L);

		// Assert
		InOrder order = inOrder(followService, postLikeRepository, notificationService);
		order.verify(followService).requireCanView("bob", ali);
		order.verify(postLikeRepository).insertIfAbsent(2L, 10L);
		order.verify(notificationService).createNotification(ali, bob, NotificationType.POST_LIKE, 10L);
	}

	/**
	 * Replays a double-click: two like requests both find nothing to delete,
	 * the other one inserts first, and this one's insert hits the unique
	 * constraint and does nothing (0 rows). Only the request that inserted may
	 * notify, or ali would get two "bob liked your post" notifications.
	 */
	@Test
	void toggleLike_sendsNoNotification_whenConcurrentRequestLikedFirst() {
		// Arrange
		bobAndAlisPostExist();
		when(postLikeRepository.deleteByAppUserAndPost(bob, alisPost)).thenReturn(0);
		when(postLikeRepository.insertIfAbsent(2L, 10L)).thenReturn(0);

		// Act
		postLikeService.toggleLike("bob", 10L);

		// Assert
		verify(notificationService, never()).createNotification(any(), any(), any(), any());
		verify(notificationService, never()).deleteEntityNotification(any(), any(), any(), any());
	}

	// A private account's posts can't be liked by non-followers.
	@Test
	void toggleLike_insertsNothing_whenViewerCannotSeePost() {
		// Arrange
		bobAndAlisPostExist();
		when(postLikeRepository.deleteByAppUserAndPost(bob, alisPost)).thenReturn(0);
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("bob", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> postLikeService.toggleLike("bob", 10L));

		// Assert
		verify(postLikeRepository, never()).insertIfAbsent(anyLong(), anyLong());
		verifyNoInteractions(notificationService);
	}

	@Test
	void toggleLike_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postLikeService.toggleLike("ghost", 10L));

		// Assert
		verifyNoInteractions(postLikeRepository, notificationService, followService);
	}

	@Test
	void toggleLike_throwsNotFound_whenPostMissing() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postLikeService.toggleLike("bob", 99L));

		// Assert
		verifyNoInteractions(postLikeRepository, notificationService, followService);
	}

	// ---------------------------------------------------------------- count

	@Test
	void getLikeCount_returnsRepositoryCount_whenViewerCanSeePost() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		when(postLikeRepository.countByPost(alisPost)).thenReturn(7L);

		// Act
		Long count = postLikeService.getLikeCount(10L, "bob");

		// Assert
		assertEquals(7L, count);
		verify(followService).requireCanView("bob", ali);
	}

	@Test
	void getLikeCount_throwsNotFound_whenPostMissing() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postLikeService.getLikeCount(99L, "bob"));

		// Assert
		verifyNoInteractions(followService, postLikeRepository);
	}

	// Like counts on a private account's posts are private too.
	@Test
	void getLikeCount_throwsForbidden_whenViewerCannotSeePost() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("bob", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> postLikeService.getLikeCount(10L, "bob"));

		// Assert
		verifyNoInteractions(postLikeRepository);
	}

	// ---------------------------------------------------------------- likes by user

	// Pass-through: the exact-argument stub proves bob's likes were asked for.
	@Test
	void getLikesByUser_returnsRepositoryPage() {
		// Arrange
		Pageable pageable = PageRequest.of(0, 10);
		Page<PostLike> page = new PageImpl<>(List.of(new PostLike()));
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postLikeRepository.findByAppUser(bob, pageable)).thenReturn(page);

		// Act
		Page<PostLike> result = postLikeService.getLikesByUser("bob", pageable);

		// Assert
		assertSame(page, result);
	}

	@Test
	void getLikesByUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postLikeService.getLikesByUser("ghost", PageRequest.of(0, 10)));

		// Assert
		verifyNoInteractions(postLikeRepository);
	}

	// ---------------------------------------------------------------- is liked

	// The answer is about the caller's own like, so there is no privacy check;
	// the exact-argument stub proves it asks about bob and post 10.
	@Test
	void isLikedByUser_returnsRepositoryAnswer() {
		// Arrange
		bobAndAlisPostExist();
		when(postLikeRepository.existsByAppUserAndPost(bob, alisPost)).thenReturn(true);

		// Act
		boolean liked = postLikeService.isLikedByUser("bob", 10L);

		// Assert
		assertTrue(liked);
	}

	@Test
	void isLikedByUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postLikeService.isLikedByUser("ghost", 10L));

		// Assert
		verifyNoInteractions(postRepository, postLikeRepository);
	}

	@Test
	void isLikedByUser_throwsNotFound_whenPostMissing() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> postLikeService.isLikedByUser("bob", 99L));

		// Assert
		verifyNoInteractions(postLikeRepository);
	}
}
