package com.instragram.project.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.comment.request.WriteCommentRequest;
import com.instragram.project.dto.comment.response.GetCommentResponse;
import com.instragram.project.dto.follow.response.FollowRequestResponse;
import com.instragram.project.dto.notification.NotificationResponse;
import com.instragram.project.dto.post.response.GetPostResponse;
import com.instragram.project.dto.reply.request.WriteReplyRequest;
import com.instragram.project.dto.reply.response.GetReplyResponse;
import com.instragram.project.dto.search.response.GetSearchResponse;
import com.instragram.project.dto.security.request.SignUpRequest;
import com.instragram.project.dto.user.request.SearchUserResponse;
import com.instragram.project.dto.user.response.GetCurrentUserResponse;
import com.instragram.project.dto.user.response.GetUserResponse;
import com.instragram.project.dto.user.response.SignUpResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.enums.FollowRequestStatus;
import com.instragram.project.enums.NotificationType;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.FollowRequest;
import com.instragram.project.model.Notification;
import com.instragram.project.model.Post;
import com.instragram.project.model.RecentSearch;
import com.instragram.project.repository.CommentRepository;
import com.instragram.project.repository.PostRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The service tests mock MappingMethods, so this is the only place its real
 * code runs. Here MappingMethods is real and its dependencies are the fakes.
 * <p>
 * {@code buildProfilePictureUrl} reads the host from the current HTTP request.
 * Users without a picture never reach that code, so most tests use them and
 * need no request. The tests that do need one bind a
 * {@link MockHttpServletRequest} (http://localhost, empty context path) and
 * {@link #clearRequest} unbinds it so it can't leak into other tests.
 */
@ExtendWith(MockitoExtension.class)
class MappingMethodsTest {

	private static final LocalDateTime CREATED = LocalDateTime.of(2026, 11, 21, 12, 0);
	private static final LocalDateTime UPDATED = LocalDateTime.of(2026, 11, 21, 13, 0);

	@Mock
	PasswordEncoder encoder;
	@Mock
	PostRepository postRepository;
	@Mock
	CommentRepository commentRepository;

	@InjectMocks
	MappingMethods mappingMethods;

	@AfterEach
	void clearRequest() {
		RequestContextHolder.resetRequestAttributes();
	}

	private static void bindRequest() {
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
	}

	// Every field set to a distinct value, so a converter that copies one field
	// into another (bio into username, createdAt into updatedAt) fails.
	private static AppUser john() {
		AppUser john = new AppUser();
		john.setId(1L);
		john.setUsername("john");
		john.setEmail("john@email.com");
		john.setPassword("hashed");
		john.setBioText("hello");
		john.setAccountStatus(AccountStatus.PRIVATE);
		john.setCreatedAt(CREATED);
		john.setUpdatedAt(UPDATED);
		return john;
	}

	// The stored password must be the encoder's output. Storing the raw text
	// would put every password in the database in plain sight.
	@Test
	void convertSignUpRequestToAppUserEntity_storesHashedPassword() {
		// Arrange
		when(encoder.encode("password123")).thenReturn("hashed");

		// Act
		AppUser user = mappingMethods
		                             .convertSignUpRequestToAppUserEntity(
		                                   new SignUpRequest("john@email.com", "john", "password123"));

		// Assert
		assertEquals("hashed", user.getPassword());
		assertNotEquals("password123", user.getPassword(), "the raw password must never be stored");
		assertEquals("john", user.getUsername());
		assertEquals("john@email.com", user.getEmail());
	}

	// The sign-up response must carry the DB-assigned id and timestamp, which
	// the frontend uses straight away.
	@Test
	void convertAppUserEntityToSignUpResponse_copiesPublicFields() {
		// Arrange
		LocalDateTime createdAt = LocalDateTime.of(2026, 11, 21, 12, 0);
		AppUser saved = new AppUser();
		saved.setId(1L);
		saved.setUsername("john");
		saved.setEmail("john@email.com");
		saved.setPassword("hashed");
		saved.setCreatedAt(createdAt);

		// Act
		SignUpResponse response = mappingMethods.convertAppUserEntityToSignUpResponse(saved);

		// Assert
		assertEquals(1L, response.getId());
		assertEquals("john", response.getUsername());
		assertEquals("john@email.com", response.getEmail());
		assertEquals(createdAt, response.getCreatedAt());
	}

	// The public view feeds profiles, follower lists and comments. A missing
	// accountStatus would make every profile look public to the frontend.
	@Test
	void convertAppUserEntityToGetUserResponse_copiesPublicFields() {
		// Act
		GetUserResponse response = mappingMethods.convertAppUserEntityToGetUserResponse(john());

		// Assert
		assertEquals(1L, response.getId());
		assertEquals("john", response.getUsername());
		assertEquals("hello", response.getBioText());
		assertEquals(AccountStatus.PRIVATE, response.getAccountStatus());
		assertEquals(CREATED, response.getCreatedAt());
		assertEquals(UPDATED, response.getUpdatedAt());
		assertNull(response.getProfilePictureUrl());
	}

	// The caller's own view adds the email. Without it the settings page would
	// show an empty email field.
	@Test
	void convertAppUserEntityToGetCurrentUserResponse_includesEmail() {
		// Act
		GetCurrentUserResponse response = mappingMethods.convertAppUserEntityToGetCurrentUserResponse(john());

		// Assert
		assertEquals(1L, response.getId());
		assertEquals("john", response.getUsername());
		assertEquals("john@email.com", response.getEmail());
		assertEquals("hello", response.getBioText());
		assertEquals(AccountStatus.PRIVATE, response.getAccountStatus());
		assertEquals(CREATED, response.getCreatedAt());
		assertEquals(UPDATED, response.getUpdatedAt());
		assertNull(response.getProfilePictureUrl());
	}

	// Search results and the likers list link to the profile by id and show the
	// username, so both must be copied.
	@Test
	void convertAppUserEntityToSearchUserResponse_copiesIdAndUsername() {
		// Act
		SearchUserResponse response = mappingMethods.convertAppUserEntityToSearchUserResponse(john());

		// Assert
		assertEquals(1L, response.getId());
		assertEquals("john", response.getUsername());
		assertNull(response.getProfilePictureUrl());
	}

	// UserSearchResults.tsx renders user.bioText under each result, so the
	// search DTO must carry it.
	@Disabled("B49: convertAppUserEntityToSearchUserResponse never copies bioText")
	@Test
	void convertAppUserEntityToSearchUserResponse_copiesBio() {
		// Act
		SearchUserResponse response = mappingMethods.convertAppUserEntityToSearchUserResponse(john());

		// Assert
		assertEquals("hello", response.getBioText());
	}

	// No picture must give a null URL, which the frontend turns into the default
	// avatar. A URL here would point at an endpoint that answers 404.
	@Test
	void buildProfilePictureUrl_returnsNull_whenUserHasNoPicture() {
		// Arrange
		AppUser john = john(); // hasProfilePicture defaults to false

		// Act + Assert
		assertNull(mappingMethods.buildProfilePictureUrl(john));
	}

	// The URL must be absolute and carry the user's id. A relative URL would
	// resolve against the frontend's origin, not the API's.
	@Test
	void buildProfilePictureUrl_pointsAtPreviewEndpoint_whenUserHasPicture() {
		// Arrange
		bindRequest();
		AppUser john = john();
		john.setHasProfilePicture(true);

		// Act
		String url = mappingMethods.buildProfilePictureUrl(john);

		// Assert
		assertEquals("http://localhost/api/instagram/users/id/1/profile-image/preview", url);
	}

	// A request card shows both people. Only bob has a picture, so a converter
	// that built both URLs from the same user would put a URL on the wrong side.
	@Test
	void convertFollowRequestToResponse_copiesBothSidesAndStatus() {
		// Arrange
		bindRequest();
		AppUser ali = new AppUser();
		ali.setId(1L);
		ali.setUsername("ali");
		AppUser bob = new AppUser();
		bob.setId(2L);
		bob.setUsername("bob");
		bob.setHasProfilePicture(true);
		FollowRequest request = new FollowRequest();
		request.setId(5L);
		request.setRequester(ali);
		request.setTarget(bob);
		request.setStatus(FollowRequestStatus.PENDING);
		request.setCreatedAt(CREATED);

		// Act
		FollowRequestResponse response = mappingMethods.convertFollowRequestToResponse(request);

		// Assert
		assertEquals(5L, response.getRequestId());
		assertEquals("ali", response.getRequesterUsername());
		assertNull(response.getRequesterProfilePictureUrl());
		assertEquals("bob", response.getTargetUsername());
		assertEquals("http://localhost/api/instagram/users/id/2/profile-image/preview",
		      response.getTargetProfilePictureUrl());
		assertEquals("PENDING", response.getStatus());
		assertEquals(CREATED, response.getCreatedAt());
	}

	// The image URL is built from the POST id (10) and the author's picture from
	// the USER id (1). Distinct ids catch building either from the wrong one.
	@Test
	void convertPostEntityToGetPostResponse_copiesFieldsAndBuildsImageUrl() {
		// Arrange
		bindRequest();
		AppUser john = john();
		Post post = new Post();
		post.setId(10L);
		post.setAppUser(john);
		post.setDescription("at the beach");
		post.setCreatedAt(CREATED);
		post.setUpdatedAt(UPDATED);

		// Act
		GetPostResponse response = mappingMethods.convertPostEntityToGetPostResponse(post);

		// Assert
		assertEquals(10L, response.getId());
		assertEquals("john", response.getUsername());
		assertEquals("http://localhost/api/instagram/posts/image/10", response.getImageUrl());
		assertNull(response.getProfilePictureUrl());
		assertEquals("at the beach", response.getDescription());
		assertEquals(CREATED, response.getCreatedAt());
		assertEquals(UPDATED, response.getUpdatedAt());
	}

	// The tests above only cover the no-picture case for the converters. This
	// one catches the public view leaving the URL out when there is a picture.
	@Test
	void convertAppUserEntityToGetUserResponse_includesPictureUrl_whenUserHasPicture() {
		// Arrange
		bindRequest();
		AppUser john = john();
		john.setHasProfilePicture(true);

		// Act
		GetUserResponse response = mappingMethods.convertAppUserEntityToGetUserResponse(john);

		// Assert
		assertEquals("http://localhost/api/instagram/users/id/1/profile-image/preview",
		      response.getProfilePictureUrl());
	}

	// The post comes from the repository by the request's postId, and the author
	// is the caller passed in, never anything from the request body. Catches
	// attaching the comment to the wrong post or to a client-chosen user.
	@Test
	void convertWriteCommentRequestToCommentEntity_setsContentAuthorAndPost() {
		// Arrange
		AppUser john = john();
		Post post = new Post();
		post.setId(10L);
		when(postRepository.findById(10L)).thenReturn(Optional.of(post));

		// Act
		Comment comment = mappingMethods.convertWriteCommentRequestToCommentEntity(john,
		      new WriteCommentRequest("nice", 10L));

		// Assert
		assertEquals("nice", comment.getContent());
		assertSame(john, comment.getAppUser());
		assertSame(post, comment.getPost());
	}

	// A comment on a deleted post must be a 404, not a comment with a null post
	// that only fails later at the database's NOT NULL.
	@Test
	void convertWriteCommentRequestToCommentEntity_throwsNotFound_whenPostMissing() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());
		WriteCommentRequest request = new WriteCommentRequest("nice", 99L);
		AppUser john = john();

		// Act
		NotFoundException e = assertThrows(NotFoundException.class,
		      () -> mappingMethods.convertWriteCommentRequestToCommentEntity(john, request));

		// Assert
		assertEquals("Post with id 99 was not found.", e.getMessage());
	}

	// The comment list shows each author's name and links to their profile, so
	// the nested user needs both id and username, not just the comment fields.
	@Test
	void convertCommentEntityToGetCommentResponse_copiesFieldsAndPublicAuthor() {
		// Arrange
		Comment comment = new Comment();
		comment.setId(50L);
		comment.setContent("nice");
		comment.setCreatedAt(CREATED);
		comment.setAppUser(john());

		// Act
		GetCommentResponse response = mappingMethods.convertCommentEntityToGetCommentResponse(comment);

		// Assert
		assertEquals(50L, response.getId());
		assertEquals("nice", response.getContent());
		assertEquals(CREATED, response.getCreatedAt());
		assertEquals(1L, response.getAppUser().getId());
		assertEquals("john", response.getAppUser().getUsername());
	}

	// The comment comes from the repository by the request's commentId and the
	// author is the caller passed in. Catches attaching the reply to the wrong
	// comment or to a client-chosen user.
	@Test
	void convertWriteReplyRequestToCommentReplyEntity_setsContentAuthorAndComment() {
		// Arrange
		AppUser john = john();
		Comment comment = new Comment();
		comment.setId(50L);
		when(commentRepository.findById(50L)).thenReturn(Optional.of(comment));

		// Act
		CommentReply reply = mappingMethods.convertWriteReplyRequestToCommentReplyEntity(john,
		      new WriteReplyRequest("thanks", 50L));

		// Assert
		assertEquals("thanks", reply.getContent());
		assertSame(john, reply.getAppUser());
		assertSame(comment, reply.getComment());
	}

	// A reply to a deleted comment must be a 404, not a reply with a null
	// comment that only fails later at the database's NOT NULL.
	@Test
	void convertWriteReplyRequestToCommentReplyEntity_throwsNotFound_whenCommentMissing() {
		// Arrange
		when(commentRepository.findById(99L)).thenReturn(Optional.empty());
		WriteReplyRequest request = new WriteReplyRequest("thanks", 99L);
		AppUser john = john();

		// Act
		NotFoundException e = assertThrows(NotFoundException.class,
		      () -> mappingMethods.convertWriteReplyRequestToCommentReplyEntity(john, request));

		// Assert
		assertEquals("Comment with id 99 was not found.", e.getMessage());
	}

	// Replies render with their author's name and profile link, so the nested
	// user needs both id and username, not just the reply fields.
	@Test
	void convertCommentReplyEntityToGetCommentReplyResponse_copiesFieldsAndAuthor() {
		// Arrange
		CommentReply reply = new CommentReply();
		reply.setId(70L);
		reply.setContent("thanks");
		reply.setCreatedAt(CREATED);
		reply.setAppUser(john());

		// Act
		GetReplyResponse response = mappingMethods.convertCommentReplyEntityToGetCommentReplyResponse(reply);

		// Assert
		assertEquals(70L, response.getId());
		assertEquals("thanks", response.getContent());
		assertEquals(CREATED, response.getCreatedAt());
		assertEquals(1L, response.getAppUser().getId());
		assertEquals("john", response.getAppUser().getUsername());
	}

	private static Notification notification(Long id, NotificationType type) {
		Notification notification = new Notification();
		notification.setId(id);
		notification.setSender(john());
		notification.setNotificationType(type);
		notification.setEntityId(40L);
		notification.setRead(true);
		notification.setCreatedAt(CREATED);
		return notification;
	}

	// The frontend switches on the type's name and links to entityId, and read
	// is set to true (not the default) so a converter that drops it fails. The
	// sender is nested so the bell can show who did it; the recipient is left
	// out because it is always the caller.
	@Test
	void convertNotificationToNotificationResponse_copiesFieldsAndSender() {
		// Arrange
		Notification notification = notification(5L, NotificationType.COMMENT_LIKE);

		// Act
		NotificationResponse response = mappingMethods.convertNotificationToNotificationResponse(notification);

		// Assert
		assertEquals(5L, response.getId());
		assertEquals("COMMENT_LIKE", response.getNotificationType());
		assertEquals(40L, response.getEntityId());
		assertTrue(response.isRead());
		assertEquals(CREATED, response.getCreatedAt());
		assertEquals(1L, response.getSender().getId());
		assertEquals("john", response.getSender().getUsername());
	}

	// The repository returns newest first; the list converter must keep that
	// order, or the bell's top 3 would shuffle.
	@Test
	void convertListNotificationToListNotificationResponse_keepsOrder() {
		// Arrange
		List<Notification> notifications = List.of(notification(6L, NotificationType.REPLY),
		      notification(5L, NotificationType.FOLLOW));

		// Act
		List<NotificationResponse> responses = mappingMethods
		                                                     .convertListNotificationToListNotificationResponse(
		                                                           notifications);

		// Assert
		assertEquals(2, responses.size());
		assertEquals(6L, responses.get(0).getId());
		assertEquals(5L, responses.get(1).getId());
	}

	// The id is what the recents list's delete button sends back, and
	// createdAt orders the list; the owning user is left out.
	@Test
	void mapRecentSearchToGetSearchResponse_copiesFields() {
		// Arrange
		RecentSearch search = new RecentSearch();
		search.setId(9L);
		search.setSearchTerm("cats");
		search.setCreatedAt(CREATED);
		search.setAppUser(john());

		// Act
		GetSearchResponse response = mappingMethods.mapRecentSearchToGetSearchResponse(search);

		// Assert
		assertEquals(9L, response.getId());
		assertEquals("cats", response.getSearchTerm());
		assertEquals(CREATED, response.getCreatedAt());
	}
}
