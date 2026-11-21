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
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentLike;
import com.instragram.project.model.Post;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.CommentLikeRepository;
import com.instragram.project.repository.CommentRepository;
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
 * check: {@code deleteByAppUserAndComment} returns how many likes it removed
 * and {@code insertIfAbsent} ({@code ON CONFLICT DO NOTHING}) how many it
 * added. The tests set those counts to replay each outcome, including the ones
 * only a concurrent request can cause.
 * <p>
 * The cast: ali (id 1) owns post 10, bob (id 2) wrote comment 50 on it, cara
 * (id 3) likes the comment. Privacy follows the POST owner (ali), the
 * notification goes to the COMMENT author (bob); with one person in both roles
 * either mix-up would pass.
 */
@ExtendWith(MockitoExtension.class)
class CommentLikeServiceTest {

	@Mock
	CommentLikeRepository commentLikeRepository;
	@Mock
	AppUserRepository appUserRepository;
	@Mock
	CommentRepository commentRepository;
	@Mock
	NotificationService notificationService;
	@Mock
	FollowService followService;

	@InjectMocks
	CommentLikeService commentLikeService;

	private AppUser ali;
	private AppUser bob;
	private AppUser cara;
	private Comment bobsComment;

	@BeforeEach
	void setUp() {
		ali = user(1L, "ali");
		bob = user(2L, "bob");
		cara = user(3L, "cara");
		Post alisPost = new Post();
		alisPost.setId(10L);
		alisPost.setAppUser(ali);
		bobsComment = new Comment();
		bobsComment.setId(50L);
		bobsComment.setAppUser(bob);
		bobsComment.setPost(alisPost);
	}

	private static AppUser user(Long id, String username) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setUsername(username);
		return user;
	}

	private void caraAndBobsCommentExist() {
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(cara));
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));
	}

	// ---------------------------------------------------------------- toggle

	// A removed row means it was liked: the like's notification goes with it,
	// addressed (recipient bob, sender cara) so no one else's is touched. No
	// privacy check on this path: someone who lost access may still take their
	// like back, so followService must not even be asked.
	@Test
	void toggleLike_unlikesAndDeletesNotification_whenAlreadyLiked() {
		// Arrange
		caraAndBobsCommentExist();
		when(commentLikeRepository.deleteByAppUserAndComment(cara, bobsComment)).thenReturn(1);

		// Act
		commentLikeService.toggleLike("cara", 50L);

		// Assert
		verify(notificationService).deleteEntityNotification(2L, 3L, NotificationType.COMMENT_LIKE, 50L);
		verify(commentLikeRepository, never()).insertIfAbsent(anyLong(), anyLong());
		verify(notificationService, never()).createNotification(any(), any(), any(), any());
		verifyNoInteractions(followService);
	}

	// Nothing deleted means not liked yet: check access against the post owner,
	// insert, notify the comment author. The access check has to come before
	// the insert or a refused like would already be stored.
	@Test
	void toggleLike_likesAndNotifiesCommentAuthor_whenNotLiked() {
		// Arrange
		caraAndBobsCommentExist();
		when(commentLikeRepository.deleteByAppUserAndComment(cara, bobsComment)).thenReturn(0);
		when(commentLikeRepository.insertIfAbsent(3L, 50L)).thenReturn(1);

		// Act
		commentLikeService.toggleLike("cara", 50L);

		// Assert
		InOrder order = inOrder(followService, commentLikeRepository, notificationService);
		order.verify(followService).requireCanView("cara", ali);
		order.verify(commentLikeRepository).insertIfAbsent(3L, 50L);
		order.verify(notificationService).createNotification(bob, cara, NotificationType.COMMENT_LIKE, 50L);
	}

	/**
	 * Replays a double-click: two like requests both find nothing to delete,
	 * the other one inserts first, and this one's insert hits the unique
	 * constraint and does nothing (0 rows). Only the request that inserted may
	 * notify, or bob would get the same notification twice.
	 */
	@Test
	void toggleLike_sendsNoNotification_whenConcurrentRequestLikedFirst() {
		// Arrange
		caraAndBobsCommentExist();
		when(commentLikeRepository.deleteByAppUserAndComment(cara, bobsComment)).thenReturn(0);
		when(commentLikeRepository.insertIfAbsent(3L, 50L)).thenReturn(0);

		// Act
		commentLikeService.toggleLike("cara", 50L);

		// Assert
		verify(notificationService, never()).createNotification(any(), any(), any(), any());
		verify(notificationService, never()).deleteEntityNotification(any(), any(), any(), any());
	}

	// Comments under a private account's post can't be liked by non-followers.
	@Test
	void toggleLike_insertsNothing_whenViewerCannotSeePost() {
		// Arrange
		caraAndBobsCommentExist();
		when(commentLikeRepository.deleteByAppUserAndComment(cara, bobsComment)).thenReturn(0);
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("cara", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentLikeService.toggleLike("cara", 50L));

		// Assert
		verify(commentLikeRepository, never()).insertIfAbsent(anyLong(), anyLong());
		verifyNoInteractions(notificationService);
	}

	@Test
	void toggleLike_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentLikeService.toggleLike("ghost", 50L));

		// Assert
		verifyNoInteractions(commentLikeRepository, notificationService, followService);
	}

	@Test
	void toggleLike_throwsNotFound_whenCommentMissing() {
		// Arrange
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(cara));
		when(commentRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentLikeService.toggleLike("cara", 99L));

		// Assert
		verifyNoInteractions(commentLikeRepository, notificationService, followService);
	}

	// ---------------------------------------------------------------- count

	@Test
	void getLikeCount_returnsRepositoryCount_whenViewerCanSeePost() {
		// Arrange
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));
		when(commentLikeRepository.countByComment(bobsComment)).thenReturn(7L);

		// Act
		Long count = commentLikeService.getLikeCount(50L, "cara");

		// Assert
		assertEquals(7L, count);
		verify(followService).requireCanView("cara", ali);
	}

	@Test
	void getLikeCount_throwsNotFound_whenCommentMissing() {
		// Arrange
		when(commentRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentLikeService.getLikeCount(99L, "cara"));

		// Assert
		verifyNoInteractions(followService, commentLikeRepository);
	}

	// Like counts under a private account's post are private too.
	@Test
	void getLikeCount_throwsForbidden_whenViewerCannotSeePost() {
		// Arrange
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("cara", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentLikeService.getLikeCount(50L, "cara"));

		// Assert
		verifyNoInteractions(commentLikeRepository);
	}

	// ---------------------------------------------------------------- likes by user

	// Pass-through: the exact-argument stub proves cara's likes were asked for.
	@Test
	void getLikesByUser_returnsRepositoryPage() {
		// Arrange
		Pageable pageable = PageRequest.of(0, 10);
		Page<CommentLike> page = new PageImpl<>(List.of(new CommentLike()));
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(cara));
		when(commentLikeRepository.findByAppUser(cara, pageable)).thenReturn(page);

		// Act
		Page<CommentLike> result = commentLikeService.getLikesByUser("cara", pageable);

		// Assert
		assertSame(page, result);
	}

	@Test
	void getLikesByUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class,
		      () -> commentLikeService.getLikesByUser("ghost", PageRequest.of(0, 10)));

		// Assert
		verifyNoInteractions(commentLikeRepository);
	}

	// ---------------------------------------------------------------- is liked

	// The answer is about the caller's own like, so there is no privacy check;
	// the exact-argument stub proves it asks about cara and comment 50.
	@Test
	void isLikedByUser_returnsRepositoryAnswer() {
		// Arrange
		caraAndBobsCommentExist();
		when(commentLikeRepository.existsByAppUserAndComment(cara, bobsComment)).thenReturn(true);

		// Act
		boolean liked = commentLikeService.isLikedByUser("cara", 50L);

		// Assert
		assertTrue(liked);
	}

	@Test
	void isLikedByUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentLikeService.isLikedByUser("ghost", 50L));

		// Assert
		verifyNoInteractions(commentRepository, commentLikeRepository);
	}

	@Test
	void isLikedByUser_throwsNotFound_whenCommentMissing() {
		// Arrange
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(cara));
		when(commentRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentLikeService.isLikedByUser("cara", 99L));

		// Assert
		verifyNoInteractions(commentLikeRepository);
	}
}
