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
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.CommentReplyLike;
import com.instragram.project.model.Post;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.CommentReplyLikeRepository;
import com.instragram.project.repository.CommentReplyRepository;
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
 * check: {@code deleteByAppUserAndCommentReply} returns how many likes it
 * removed and {@code insertIfAbsent} ({@code ON CONFLICT DO NOTHING}) how many
 * it added. The tests set those counts to replay each outcome, including the
 * ones only a concurrent request can cause.
 * <p>
 * The cast: ali (id 1) owns post 10, bob (id 2) wrote comment 50 on it, cara
 * (id 3) wrote reply 70 to that comment, dan (id 4) likes the reply. Privacy
 * follows the POST owner (ali, two hops up), the notification goes to the
 * REPLY author (cara); bob is the wrong answer for both, so stopping one hop
 * short (the comment's author) fails too.
 */
@ExtendWith(MockitoExtension.class)
class CommentReplyLikeServiceTest {

	@Mock
	CommentReplyLikeRepository commentReplyLikeRepository;
	@Mock
	AppUserRepository appUserRepository;
	@Mock
	CommentReplyRepository commentReplyRepository;
	@Mock
	NotificationService notificationService;
	@Mock
	FollowService followService;

	@InjectMocks
	CommentReplyLikeService commentReplyLikeService;

	private AppUser ali;
	private AppUser cara;
	private AppUser dan;
	private CommentReply carasReply;

	@BeforeEach
	void setUp() {
		ali = user(1L, "ali");
		AppUser bob = user(2L, "bob");
		cara = user(3L, "cara");
		dan = user(4L, "dan");
		Post alisPost = new Post();
		alisPost.setId(10L);
		alisPost.setAppUser(ali);
		Comment bobsComment = new Comment();
		bobsComment.setId(50L);
		bobsComment.setAppUser(bob);
		bobsComment.setPost(alisPost);
		carasReply = new CommentReply();
		carasReply.setId(70L);
		carasReply.setAppUser(cara);
		carasReply.setComment(bobsComment);
	}

	private static AppUser user(Long id, String username) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setUsername(username);
		return user;
	}

	private void danAndCarasReplyExist() {
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));
	}

	// ---------------------------------------------------------------- toggle

	// A removed row means it was liked: the like's notification goes with it,
	// addressed (recipient cara, sender dan) so no one else's is touched. No
	// privacy check on this path: someone who lost access may still take their
	// like back, so followService must not even be asked.
	@Test
	void toggleLike_unlikesAndDeletesNotification_whenAlreadyLiked() {
		// Arrange
		danAndCarasReplyExist();
		when(commentReplyLikeRepository.deleteByAppUserAndCommentReply(dan, carasReply)).thenReturn(1);

		// Act
		commentReplyLikeService.toggleLike("dan", 70L);

		// Assert
		verify(notificationService).deleteEntityNotification(3L, 4L, NotificationType.REPLY_LIKE, 70L);
		verify(commentReplyLikeRepository, never()).insertIfAbsent(anyLong(), anyLong());
		verify(notificationService, never()).createNotification(any(), any(), any(), any());
		verifyNoInteractions(followService);
	}

	// Nothing deleted means not liked yet: check access against the post owner,
	// insert, notify the reply author. The access check has to come before
	// the insert or a refused like would already be stored.
	@Test
	void toggleLike_likesAndNotifiesReplyAuthor_whenNotLiked() {
		// Arrange
		danAndCarasReplyExist();
		when(commentReplyLikeRepository.deleteByAppUserAndCommentReply(dan, carasReply)).thenReturn(0);
		when(commentReplyLikeRepository.insertIfAbsent(4L, 70L)).thenReturn(1);

		// Act
		commentReplyLikeService.toggleLike("dan", 70L);

		// Assert
		InOrder order = inOrder(followService, commentReplyLikeRepository, notificationService);
		order.verify(followService).requireCanView("dan", ali);
		order.verify(commentReplyLikeRepository).insertIfAbsent(4L, 70L);
		order.verify(notificationService).createNotification(cara, dan, NotificationType.REPLY_LIKE, 70L);
	}

	/**
	 * Replays a double-click: two like requests both find nothing to delete,
	 * the other one inserts first, and this one's insert hits the unique
	 * constraint and does nothing (0 rows). Only the request that inserted may
	 * notify, or cara would get the same notification twice.
	 */
	@Test
	void toggleLike_sendsNoNotification_whenConcurrentRequestLikedFirst() {
		// Arrange
		danAndCarasReplyExist();
		when(commentReplyLikeRepository.deleteByAppUserAndCommentReply(dan, carasReply)).thenReturn(0);
		when(commentReplyLikeRepository.insertIfAbsent(4L, 70L)).thenReturn(0);

		// Act
		commentReplyLikeService.toggleLike("dan", 70L);

		// Assert
		verify(notificationService, never()).createNotification(any(), any(), any(), any());
		verify(notificationService, never()).deleteEntityNotification(any(), any(), any(), any());
	}

	// Replies under a private account's post can't be liked by non-followers.
	@Test
	void toggleLike_insertsNothing_whenViewerCannotSeePost() {
		// Arrange
		danAndCarasReplyExist();
		when(commentReplyLikeRepository.deleteByAppUserAndCommentReply(dan, carasReply)).thenReturn(0);
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("dan", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentReplyLikeService.toggleLike("dan", 70L));

		// Assert
		verify(commentReplyLikeRepository, never()).insertIfAbsent(anyLong(), anyLong());
		verifyNoInteractions(notificationService);
	}

	@Test
	void toggleLike_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyLikeService.toggleLike("ghost", 70L));

		// Assert
		verifyNoInteractions(commentReplyLikeRepository, notificationService, followService);
	}

	@Test
	void toggleLike_throwsNotFound_whenReplyMissing() {
		// Arrange
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));
		when(commentReplyRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyLikeService.toggleLike("dan", 99L));

		// Assert
		verifyNoInteractions(commentReplyLikeRepository, notificationService, followService);
	}

	// ---------------------------------------------------------------- count

	@Test
	void getLikeCount_returnsRepositoryCount_whenViewerCanSeePost() {
		// Arrange
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));
		when(commentReplyLikeRepository.countByCommentReply(carasReply)).thenReturn(7L);

		// Act
		Long count = commentReplyLikeService.getLikeCount(70L, "dan");

		// Assert
		assertEquals(7L, count);
		verify(followService).requireCanView("dan", ali);
	}

	@Test
	void getLikeCount_throwsNotFound_whenReplyMissing() {
		// Arrange
		when(commentReplyRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyLikeService.getLikeCount(99L, "dan"));

		// Assert
		verifyNoInteractions(followService, commentReplyLikeRepository);
	}

	// Like counts under a private account's post are private too.
	@Test
	void getLikeCount_throwsForbidden_whenViewerCannotSeePost() {
		// Arrange
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("dan", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentReplyLikeService.getLikeCount(70L, "dan"));

		// Assert
		verifyNoInteractions(commentReplyLikeRepository);
	}

	// ---------------------------------------------------------------- likes by user

	// Pass-through: the exact-argument stub proves dan's likes were asked for.
	@Test
	void getLikesByUser_returnsRepositoryPage() {
		// Arrange
		Pageable pageable = PageRequest.of(0, 10);
		Page<CommentReplyLike> page = new PageImpl<>(List.of(new CommentReplyLike()));
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));
		when(commentReplyLikeRepository.findByAppUser(dan, pageable)).thenReturn(page);

		// Act
		Page<CommentReplyLike> result = commentReplyLikeService.getLikesByUser("dan", pageable);

		// Assert
		assertSame(page, result);
	}

	@Test
	void getLikesByUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class,
		      () -> commentReplyLikeService.getLikesByUser("ghost", PageRequest.of(0, 10)));

		// Assert
		verifyNoInteractions(commentReplyLikeRepository);
	}

	// ---------------------------------------------------------------- is liked

	// The answer is about the caller's own like, so there is no privacy check;
	// the exact-argument stub proves it asks about dan and reply 70.
	@Test
	void isLikedByUser_returnsRepositoryAnswer() {
		// Arrange
		danAndCarasReplyExist();
		when(commentReplyLikeRepository.existsByAppUserAndCommentReply(dan, carasReply)).thenReturn(true);

		// Act
		boolean liked = commentReplyLikeService.isLikedByUser("dan", 70L);

		// Assert
		assertTrue(liked);
	}

	@Test
	void isLikedByUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyLikeService.isLikedByUser("ghost", 70L));

		// Assert
		verifyNoInteractions(commentReplyRepository, commentReplyLikeRepository);
	}

	@Test
	void isLikedByUser_throwsNotFound_whenReplyMissing() {
		// Arrange
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));
		when(commentReplyRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyLikeService.isLikedByUser("dan", 99L));

		// Assert
		verifyNoInteractions(commentReplyLikeRepository);
	}
}
