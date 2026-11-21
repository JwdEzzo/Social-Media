package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.comment.request.EditCommentRequest;
import com.instragram.project.dto.comment.request.WriteCommentRequest;
import com.instragram.project.enums.NotificationType;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.Post;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.CommentRepository;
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
 * Every collaborator is a mock. {@link MappingMethods} is mocked, so its real
 * code (including the post lookup inside the request converter) is tested in
 * {@code MappingMethodsTest}. The privacy rule itself is
 * {@link FollowService#requireCanView}, tested in {@code FollowServiceTest};
 * here it is only checked that the right owner is passed to it and that a
 * refusal stops the method.
 * <p>
 * The cast: ali (id 1001) owns post 10, bob (id 1002) commented on it (comment
 * 50), cara (id 1003) is unrelated. The ids are above 127 on purpose: Java
 * caches boxed {@code Long}s only up to 127, so ids this large make an
 * ownership check that compares {@code Long}s with {@code ==} fail instead of
 * passing by luck.
 */
@ExtendWith(MockitoExtension.class)
class CommentServiceTest {

	@Mock
	CommentRepository commentRepository;
	@Mock
	AppUserRepository appUserRepository;
	@Mock
	MappingMethods mappingMethods;
	@Mock
	NotificationService notificationService;
	@Mock
	FollowService followService;
	@Mock
	PostRepository postRepository;

	@InjectMocks
	CommentService commentService;

	private final Pageable pageable = PageRequest.of(0, 10);

	private AppUser ali;
	private AppUser bob;
	private AppUser cara;
	private Post alisPost;
	private Comment bobsComment;

	@BeforeEach
	void setUp() {
		ali = user(1001L, "ali");
		bob = user(1002L, "bob");
		cara = user(1003L, "cara");
		alisPost = new Post();
		alisPost.setId(10L);
		alisPost.setAppUser(ali);
		bobsComment = new Comment();
		bobsComment.setId(50L);
		bobsComment.setContent("nice");
		bobsComment.setAppUser(bob);
		bobsComment.setPost(alisPost);
	}

	private static AppUser user(Long id, String username) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setUsername(username);
		return user;
	}

	// A second object for the same row, as a separate query would load it.
	// AppUser has no equals, so only an id comparison can tell these are the
	// same user. Long.valueOf above 127 builds a new Long, so the copy's id is
	// a different object too and an `==` comparison of the ids fails.
	private static AppUser loadedAgain(AppUser original) {
		return user(Long.valueOf(original.getId().longValue()), original.getUsername());
	}

	// ---------------------------------------------------------------- create

	/**
	 * The notification must carry the SAVED comment's id: deleting a comment
	 * removes only the notifications whose entityId is its id. The
	 * mapper's output has no id yet, so the save stub returns a different object
	 * with id 77; notifying with the pre-save entity would send entityId null and
	 * fail the exact-argument verify.
	 */
	@Test
	void createComment_savesAndNotifiesPostOwner_whenViewerCanSeePost() {
		// Arrange
		WriteCommentRequest request = new WriteCommentRequest("nice", 10L);
		Comment mapped = new Comment();
		mapped.setContent("nice");
		mapped.setAppUser(bob);
		mapped.setPost(alisPost);
		Comment saved = new Comment();
		saved.setId(77L);
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(mappingMethods.convertWriteCommentRequestToCommentEntity(bob, request)).thenReturn(mapped);
		when(commentRepository.save(mapped)).thenReturn(saved);

		// Act
		commentService.createComment(request, "bob");

		// Assert
		InOrder order = inOrder(followService, commentRepository, notificationService);
		order.verify(followService).requireCanView("bob", ali);
		order.verify(commentRepository).save(mapped);
		order.verify(notificationService).createNotification(ali, bob, NotificationType.COMMENT, 77L);
	}

	// A deleted account's leftover token must not be able to comment; without
	// the lookup the comment would be saved with a null author.
	@Test
	void createComment_throwsNotFound_whenUserMissing() {
		// Arrange
		WriteCommentRequest request = new WriteCommentRequest("nice", 10L);
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentService.createComment(request, "ghost"));

		// Assert
		verifyNoInteractions(mappingMethods, followService, commentRepository, notificationService);
	}

	// The converter is what looks the post up. If its NotFoundException were
	// swallowed, a comment could be saved against a post that doesn't exist.
	@Test
	void createComment_throwsNotFound_whenPostMissing() {
		// Arrange
		WriteCommentRequest request = new WriteCommentRequest("nice", 99L);
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(mappingMethods.convertWriteCommentRequestToCommentEntity(bob, request))
		                                                                            .thenThrow(new NotFoundException(
		                                                                                  "Post with id 99 was not found."));

		// Act
		assertThrows(NotFoundException.class, () -> commentService.createComment(request, "bob"));

		// Assert
		verifyNoInteractions(followService, commentRepository, notificationService);
	}

	// Commenting on a private account's post you don't follow must be refused
	// BEFORE the save; checking after would leave the comment in the database.
	@Test
	void createComment_savesNothing_whenViewerCannotSeePost() {
		// Arrange
		WriteCommentRequest request = new WriteCommentRequest("nice", 10L);
		Comment mapped = new Comment();
		mapped.setAppUser(cara);
		mapped.setPost(alisPost);
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(cara));
		when(mappingMethods.convertWriteCommentRequestToCommentEntity(cara, request)).thenReturn(mapped);
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("cara", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentService.createComment(request, "cara"));

		// Assert
		verify(commentRepository, never()).save(any());
		verifyNoInteractions(notificationService);
	}

	// ---------------------------------------------------------------- read

	// The privacy check must be made against the post's OWNER, not the viewer.
	// The page itself is a pass-through, so assertSame is enough.
	@Test
	void findByPostId_returnsRepositoryPage_whenViewerCanSeePost() {
		// Arrange
		Page<Comment> page = new PageImpl<>(List.of(bobsComment));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		when(commentRepository.findByPostId(10L, pageable)).thenReturn(page);

		// Act
		Page<Comment> result = commentService.findByPostId(10L, "cara", pageable);

		// Assert
		assertSame(page, result);
		verify(followService).requireCanView("cara", ali);
	}

	// Logged-out viewers arrive as null (the controller maps a missing
	// Authentication to null). The service must hand that to the privacy rule,
	// which allows public posts, rather than look the viewer up and 404.
	@Test
	void findByPostId_passesNullViewerToPrivacyRule_whenAnonymous() {
		// Arrange
		Page<Comment> page = new PageImpl<>(List.of(bobsComment));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		when(commentRepository.findByPostId(10L, pageable)).thenReturn(page);

		// Act
		Page<Comment> result = commentService.findByPostId(10L, null, pageable);

		// Assert
		assertSame(page, result);
		verify(followService).requireCanView(null, ali);
		verifyNoInteractions(appUserRepository);
	}

	// Without the post lookup a missing post would return an empty page (200)
	// instead of a 404.
	@Test
	void findByPostId_throwsNotFound_whenPostMissing() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentService.findByPostId(99L, "cara", pageable));

		// Assert
		verifyNoInteractions(followService, commentRepository);
	}

	// A private account's comments are as private as its posts.
	@Test
	void findByPostId_returnsNothing_whenViewerCannotSeePost() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("cara", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentService.findByPostId(10L, "cara", pageable));

		// Assert
		verifyNoInteractions(commentRepository);
	}

	// ---------------------------------------------------------------- count

	@Test
	void getCommentCount_returnsRepositoryCount_whenViewerCanSeePost() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		when(commentRepository.countByPostId(10L)).thenReturn(3L);

		// Act
		long count = commentService.getCommentCount(10L, "cara");

		// Assert
		assertEquals(3L, count);
		verify(followService).requireCanView("cara", ali);
	}

	// A count of 0 for a post that doesn't exist would hide a broken link.
	@Test
	void getCommentCount_throwsNotFound_whenPostMissing() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentService.getCommentCount(99L, "cara"));

		// Assert
		verifyNoInteractions(followService, commentRepository);
	}

	// Even the number of comments says something about a private account's
	// activity, so it is gated like the comments themselves.
	@Test
	void getCommentCount_throwsForbidden_whenViewerCannotSeePost() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("cara", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentService.getCommentCount(10L, "cara"));

		// Assert
		verify(commentRepository, never()).countByPostId(anyLong());
	}

	// ---------------------------------------------------------------- edit

	// The new text must land on the loaded entity before the save; saving
	// first (or saving a copy) would persist the old text.
	@Test
	void editComment_updatesContent_whenCallerIsAuthor() {
		// Arrange
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));

		// Act
		commentService.editComment(50L, new EditCommentRequest("edited"), "bob");

		// Assert
		assertEquals("edited", bobsComment.getContent());
		verify(commentRepository).save(bobsComment);
	}

	// Unlike delete, the post owner may NOT edit someone else's words. This
	// catches copying the delete rule ("author or post owner") into edit.
	@Test
	void editComment_throwsForbidden_whenCallerIsPostOwnerButNotAuthor() {
		// Arrange
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));

		// Act
		assertThrows(ForbiddenException.class,
		      () -> commentService.editComment(50L, new EditCommentRequest("edited"), "ali"));

		// Assert
		assertEquals("nice", bobsComment.getContent());
		verify(commentRepository, never()).save(any());
	}

	// The 404 must come from the comment lookup, not an NPE reading its author.
	@Test
	void editComment_throwsNotFound_whenCommentMissing() {
		// Arrange
		when(commentRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class,
		      () -> commentService.editComment(99L, new EditCommentRequest("edited"), "bob"));

		// Assert
		verify(commentRepository, never()).save(any());
	}

	// ---------------------------------------------------------------- delete

	/**
	 * The notifications (the comment's own, its likes, its replies and their
	 * likes) must go first. The reply notifications are found through a subquery
	 * on the comment's replies, and deleting the comment cascades to those
	 * replies in the database, so deleting the comment first would leave the
	 * reply notifications behind for good. The caller is {@link #loadedAgain} so
	 * the check has to compare ids, not instances.
	 */
	@Test
	void deleteCommentByPostOrCommentOwner_deletesNotificationsThenComment_whenCallerIsAuthor() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(loadedAgain(bob)));
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));

		// Act
		commentService.deleteCommentByPostOrCommentOwner(50L, "bob");

		// Assert
		InOrder order = inOrder(notificationService, commentRepository);
		order.verify(notificationService).deleteAllForComment(50L);
		order.verify(commentRepository).deleteById(50L);
	}

	// Post owners moderate their own comment section: ali may remove bob's
	// comment from ali's post.
	@Test
	void deleteCommentByPostOrCommentOwner_deletes_whenCallerIsPostOwner() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(loadedAgain(ali)));
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));

		// Act
		commentService.deleteCommentByPostOrCommentOwner(50L, "ali");

		// Assert
		verify(notificationService).deleteAllForComment(50L);
		verify(commentRepository).deleteById(50L);
	}

	// The check is "author OR post owner"; turning it into "author AND post
	// owner" or dropping one side would let cara through or lock ali out.
	@Test
	void deleteCommentByPostOrCommentOwner_throwsForbidden_whenCallerIsNeither() {
		// Arrange
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(cara));
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));

		// Act
		assertThrows(ForbiddenException.class, () -> commentService.deleteCommentByPostOrCommentOwner(50L, "cara"));

		// Assert
		verify(commentRepository, never()).deleteById(any());
		verifyNoInteractions(notificationService);
	}

	@Test
	void deleteCommentByPostOrCommentOwner_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentService.deleteCommentByPostOrCommentOwner(50L, "ghost"));

		// Assert
		verifyNoInteractions(commentRepository, notificationService);
	}

	// Deleting a missing comment must 404 and leave notifications alone;
	// deleteAllForComment(99) on its own would be harmless, but it means the
	// ownership check was skipped.
	@Test
	void deleteCommentByPostOrCommentOwner_throwsNotFound_whenCommentMissing() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(commentRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentService.deleteCommentByPostOrCommentOwner(99L, "bob"));

		// Assert
		verify(commentRepository, never()).deleteById(any());
		verifyNoInteractions(notificationService);
	}
}
