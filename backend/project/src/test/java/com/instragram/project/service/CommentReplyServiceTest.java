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

import com.instragram.project.dto.reply.request.EditReplyRequest;
import com.instragram.project.dto.reply.request.WriteReplyRequest;
import com.instragram.project.dto.reply.response.GetReplyResponse;
import com.instragram.project.enums.NotificationType;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.Post;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.CommentReplyRepository;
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
 * Every collaborator is a mock. {@link MappingMethods} is mocked, so its real
 * code (including the comment lookup inside the request converter) is tested
 * in {@code MappingMethodsTest}. The privacy rule itself is
 * {@link FollowService#requireCanView}, tested in {@code FollowServiceTest}.
 * <p>
 * The cast: ali (id 1001) owns post 10, bob (id 1002) wrote comment 50 on it,
 * cara (id 1003) wrote reply 70 to bob's comment, dan (id 1004) is unrelated.
 * Three different people own the post, the comment and the reply, so every
 * rule has to pick the right one: privacy follows the POST owner, the
 * notification goes to the COMMENT owner, editing is for the REPLY owner.
 * <p>
 * The ids are above 127 on purpose: Java caches boxed {@code Long}s only up to
 * 127, so an ownership check that compares ids with {@code ==} fails here
 * instead of passing by luck.
 */
@ExtendWith(MockitoExtension.class)
class CommentReplyServiceTest {

	@Mock
	CommentReplyRepository commentReplyRepository;
	@Mock
	AppUserRepository appUserRepository;
	@Mock
	MappingMethods mappingMethods;
	@Mock
	NotificationService notificationService;
	@Mock
	FollowService followService;
	@Mock
	CommentRepository commentRepository;

	@InjectMocks
	CommentReplyService commentReplyService;

	private final Pageable pageable = PageRequest.of(0, 10);

	private AppUser ali;
	private AppUser bob;
	private AppUser cara;
	private AppUser dan;
	private Comment bobsComment;
	private CommentReply carasReply;

	@BeforeEach
	void setUp() {
		ali = user(1001L, "ali");
		bob = user(1002L, "bob");
		cara = user(1003L, "cara");
		dan = user(1004L, "dan");
		Post alisPost = new Post();
		alisPost.setId(10L);
		alisPost.setAppUser(ali);
		bobsComment = new Comment();
		bobsComment.setId(50L);
		bobsComment.setAppUser(bob);
		bobsComment.setPost(alisPost);
		carasReply = new CommentReply();
		carasReply.setId(70L);
		carasReply.setContent("thanks");
		carasReply.setAppUser(cara);
		carasReply.setComment(bobsComment);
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
	 * Privacy is checked against the POST owner (ali) and the notification goes
	 * to the COMMENT owner (bob); with one person in both roles either mix-up
	 * would pass. The save stub returns a different object with id 88, so
	 * notifying with the pre-save reply (id null) would fail the exact-argument
	 * verify: deleting a reply removes only the notifications carrying its id.
	 */
	@Test
	void createCommentReply_savesAndNotifiesCommentOwner_whenViewerCanSeePost() {
		// Arrange
		WriteReplyRequest request = new WriteReplyRequest("thanks", 50L);
		CommentReply mapped = new CommentReply();
		mapped.setContent("thanks");
		mapped.setAppUser(dan);
		mapped.setComment(bobsComment);
		CommentReply saved = new CommentReply();
		saved.setId(88L);
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));
		when(mappingMethods.convertWriteReplyRequestToCommentReplyEntity(dan, request)).thenReturn(mapped);
		when(commentReplyRepository.save(mapped)).thenReturn(saved);

		// Act
		commentReplyService.createCommentReply(request, "dan");

		// Assert
		InOrder order = inOrder(followService, commentReplyRepository, notificationService);
		order.verify(followService).requireCanView("dan", ali);
		order.verify(commentReplyRepository).save(mapped);
		order.verify(notificationService).createNotification(bob, dan, NotificationType.REPLY, 88L);
	}

	@Test
	void createCommentReply_throwsNotFound_whenUserMissing() {
		// Arrange
		WriteReplyRequest request = new WriteReplyRequest("thanks", 50L);
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyService.createCommentReply(request, "ghost"));

		// Assert
		verifyNoInteractions(mappingMethods, followService, commentReplyRepository, notificationService);
	}

	// @NotNull on the DTO normally stops this at the controller. The service's
	// own guard keeps a direct caller from reaching findById(null), which
	// Spring Data rejects with an exception that surfaces as a 500.
	@Test
	void createCommentReply_throwsNotFound_whenCommentIdNull() {
		// Arrange
		WriteReplyRequest request = new WriteReplyRequest("thanks", null);
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyService.createCommentReply(request, "dan"));

		// Assert
		verifyNoInteractions(mappingMethods, followService, commentReplyRepository, notificationService);
	}

	// The converter looks the comment up; its 404 must stop the save.
	@Test
	void createCommentReply_throwsNotFound_whenCommentMissing() {
		// Arrange
		WriteReplyRequest request = new WriteReplyRequest("thanks", 99L);
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));
		when(mappingMethods.convertWriteReplyRequestToCommentReplyEntity(dan, request))
		                                                                               .thenThrow(new NotFoundException(
		                                                                                     "Comment with id 99 was not found."));

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyService.createCommentReply(request, "dan"));

		// Assert
		verifyNoInteractions(followService, commentReplyRepository, notificationService);
	}

	// Replying under a private account's post must be refused BEFORE the save;
	// checking after would leave the reply in the database.
	@Test
	void createCommentReply_savesNothing_whenViewerCannotSeePost() {
		// Arrange
		WriteReplyRequest request = new WriteReplyRequest("thanks", 50L);
		CommentReply mapped = new CommentReply();
		mapped.setAppUser(dan);
		mapped.setComment(bobsComment);
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));
		when(mappingMethods.convertWriteReplyRequestToCommentReplyEntity(dan, request)).thenReturn(mapped);
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("dan", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentReplyService.createCommentReply(request, "dan"));

		// Assert
		verify(commentReplyRepository, never()).save(any());
		verifyNoInteractions(notificationService);
	}

	// ---------------------------------------------------------------- read

	/**
	 * The service maps the page itself, and the total must survive the mapping
	 * for pagination. Page size 1 with total 5 on purpose: PageImpl resets the
	 * total to the content size when a first page isn't full, so with size 10 a
	 * rewrite to {@code new PageImpl<>(list)} would also report 1 and this test
	 * couldn't tell.
	 */
	@Test
	void findByCommentId_returnsMappedPageWithTotal_whenViewerCanSeePost() {
		// Arrange
		Pageable firstOfFive = PageRequest.of(0, 1);
		GetReplyResponse response = new GetReplyResponse();
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));
		when(commentReplyRepository.findByCommentId(50L, firstOfFive))
		                                                              .thenReturn(new PageImpl<>(List.of(carasReply),
		                                                                    firstOfFive, 5));
		when(mappingMethods.convertCommentReplyEntityToGetCommentReplyResponse(carasReply)).thenReturn(response);

		// Act
		Page<GetReplyResponse> result = commentReplyService.findByCommentId(50L, "dan", firstOfFive);

		// Assert
		assertSame(response, result.getContent().get(0));
		assertEquals(5, result.getTotalElements());
		verify(followService).requireCanView("dan", ali);
	}

	@Test
	void findByCommentId_throwsNotFound_whenCommentMissing() {
		// Arrange
		when(commentRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyService.findByCommentId(99L, "dan", pageable));

		// Assert
		verifyNoInteractions(followService, commentReplyRepository);
	}

	// Replies under a private account's post are as private as the post.
	@Test
	void findByCommentId_returnsNothing_whenViewerCannotSeePost() {
		// Arrange
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("dan", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentReplyService.findByCommentId(50L, "dan", pageable));

		// Assert
		verifyNoInteractions(commentReplyRepository, mappingMethods);
	}

	// ---------------------------------------------------------------- count

	@Test
	void getReplyCount_returnsRepositoryCount_whenViewerCanSeePost() {
		// Arrange
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));
		when(commentReplyRepository.countByCommentId(50L)).thenReturn(4L);

		// Act
		long count = commentReplyService.getReplyCount(50L, "dan");

		// Assert
		assertEquals(4L, count);
		verify(followService).requireCanView("dan", ali);
	}

	// A count of 0 for a comment that doesn't exist would hide a broken link.
	@Test
	void getReplyCount_throwsNotFound_whenCommentMissing() {
		// Arrange
		when(commentRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> commentReplyService.getReplyCount(99L, "dan"));

		// Assert
		verifyNoInteractions(followService, commentReplyRepository);
	}

	@Test
	void getReplyCount_throwsForbidden_whenViewerCannotSeePost() {
		// Arrange
		when(commentRepository.findById(50L)).thenReturn(Optional.of(bobsComment));
		doThrow(new ForbiddenException("This account is private.")).when(followService).requireCanView("dan", ali);

		// Act
		assertThrows(ForbiddenException.class, () -> commentReplyService.getReplyCount(50L, "dan"));

		// Assert
		verify(commentReplyRepository, never()).countByCommentId(anyLong());
	}

	// ---------------------------------------------------------------- edit

	/**
	 * editCommentReply never calls save: the reply was loaded inside the
	 * transaction, so JPA writes the change at commit (dirty checking). With a
	 * mocked repository there is nothing to verify, so this test can only prove
	 * the loaded entity got the new text; that the flush happens is JPA's job.
	 */
	@Test
	void editCommentReply_updatesContent_whenCallerIsReplyAuthor() {
		// Arrange
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(loadedAgain(cara)));
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));

		// Act
		commentReplyService.editCommentReply(70L, new EditReplyRequest("edited"), "cara");

		// Assert
		assertEquals("edited", carasReply.getContent());
	}

	// Delete lets the comment owner in; edit must not. Catches reusing
	// canDeleteReply for edits.
	@Test
	void editCommentReply_throwsForbidden_whenCallerIsCommentOwner() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));

		// Act
		assertThrows(ForbiddenException.class,
		      () -> commentReplyService.editCommentReply(70L, new EditReplyRequest("edited"), "bob"));

		// Assert
		assertEquals("thanks", carasReply.getContent());
	}

	// Same as above for the post owner: moderators may remove, not reword.
	@Test
	void editCommentReply_throwsForbidden_whenCallerIsPostOwner() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));

		// Act
		assertThrows(ForbiddenException.class,
		      () -> commentReplyService.editCommentReply(70L, new EditReplyRequest("edited"), "ali"));

		// Assert
		assertEquals("thanks", carasReply.getContent());
	}

	@Test
	void editCommentReply_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class,
		      () -> commentReplyService.editCommentReply(70L, new EditReplyRequest("edited"), "ghost"));

		// Assert
		verifyNoInteractions(commentReplyRepository);
	}

	// The 404 must come from the reply lookup, not an NPE reading its author.
	@Test
	void editCommentReply_throwsNotFound_whenReplyMissing() {
		// Arrange
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(cara));
		when(commentReplyRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class,
		      () -> commentReplyService.editCommentReply(99L, new EditReplyRequest("edited"), "cara"));

		// Assert
		assertEquals("thanks", carasReply.getContent());
	}

	// ---------------------------------------------------------------- delete

	// Removes the reply's own notifications too (its REPLY and its likes); they
	// are keyed by entityId with no foreign key, so nothing else cleans them.
	// The caller is a separate instance so the check has to compare ids.
	@Test
	void deleteCommentReply_deletesNotificationsAndReply_whenCallerIsReplyAuthor() {
		// Arrange
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(loadedAgain(cara)));
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));

		// Act
		commentReplyService.deleteCommentReplyByPostOrCommentOrReplyOwner(70L, "cara");

		// Assert
		verify(notificationService).deleteAllForReply(70L);
		verify(commentReplyRepository).deleteById(70L);
	}

	// The comment owner may clear replies under their comment.
	@Test
	void deleteCommentReply_deletes_whenCallerIsCommentOwner() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(loadedAgain(bob)));
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));

		// Act
		commentReplyService.deleteCommentReplyByPostOrCommentOrReplyOwner(70L, "bob");

		// Assert
		verify(notificationService).deleteAllForReply(70L);
		verify(commentReplyRepository).deleteById(70L);
	}

	// The post owner moderates everything under their post, replies included.
	@Test
	void deleteCommentReply_deletes_whenCallerIsPostOwner() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(loadedAgain(ali)));
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));

		// Act
		commentReplyService.deleteCommentReplyByPostOrCommentOrReplyOwner(70L, "ali");

		// Assert
		verify(notificationService).deleteAllForReply(70L);
		verify(commentReplyRepository).deleteById(70L);
	}

	@Test
	void deleteCommentReply_throwsForbidden_whenCallerOwnsNothing() {
		// Arrange
		when(appUserRepository.findByUsername("dan")).thenReturn(Optional.of(dan));
		when(commentReplyRepository.findById(70L)).thenReturn(Optional.of(carasReply));

		// Act
		assertThrows(ForbiddenException.class,
		      () -> commentReplyService.deleteCommentReplyByPostOrCommentOrReplyOwner(70L, "dan"));

		// Assert
		verify(commentReplyRepository, never()).deleteById(any());
		verifyNoInteractions(notificationService);
	}

	@Test
	void deleteCommentReply_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class,
		      () -> commentReplyService.deleteCommentReplyByPostOrCommentOrReplyOwner(70L, "ghost"));

		// Assert
		verifyNoInteractions(commentReplyRepository, notificationService);
	}

	@Test
	void deleteCommentReply_throwsNotFound_whenReplyMissing() {
		// Arrange
		when(appUserRepository.findByUsername("cara")).thenReturn(Optional.of(cara));
		when(commentReplyRepository.findById(99L)).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class,
		      () -> commentReplyService.deleteCommentReplyByPostOrCommentOrReplyOwner(99L, "cara"));

		// Assert
		verify(commentReplyRepository, never()).deleteById(any());
		verifyNoInteractions(notificationService);
	}
}
