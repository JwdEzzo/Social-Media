package com.instragram.project.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.security.request.LoginRequest;
import com.instragram.project.dto.security.request.SignUpRequest;
import com.instragram.project.dto.security.response.LoginResponse;
import com.instragram.project.dto.user.request.SearchUserResponse;
import com.instragram.project.dto.user.request.UpdateCredentialsRequest;
import com.instragram.project.dto.user.request.UpdateProfileRequest;
import com.instragram.project.dto.user.response.GetCurrentUserResponse;
import com.instragram.project.dto.user.response.GetUserResponse;
import com.instragram.project.dto.user.response.SignUpResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.exception.AlreadyExistsException;
import com.instragram.project.exception.BadRequestException;
import com.instragram.project.exception.ConflictException;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.exception.StorageException;
import com.instragram.project.exception.UnauthorizedException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.FollowRepository;
import com.instragram.project.repository.PostLikeRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.security.jwt.JwtService;
import com.instragram.project.security.users.AppUserPrincipal;
import com.instragram.project.storage.ImageCleanup;
import com.instragram.project.storage.ImageStorage;
import com.instragram.project.utils.FieldViolation;
import java.io.IOException;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.multipart.MultipartFile;

/**
 * Every collaborator is a mock, MappingMethods included, so mapper results are
 * compared with assertSame. Faked integrity errors carry a real SQLState, which
 * SqlErrors reads.
 */
@ExtendWith(MockitoExtension.class)
public class AppUserServiceTest {

	@Mock
	AppUserRepository appUserRepository;
	@Mock
	FollowService followService;
	@Mock
	NotificationService notificationService;
	@Mock
	FollowRepository followRepository;
	@Mock
	PostRepository postRepository;
	@Mock
	PostLikeRepository postLikeRepository;
	@Mock
	ImageStorage imageStorage;
	@Mock
	ImageCleanup imageCleanup;
	@Mock
	ImageUploadValidator imageUploadValidator;
	@Mock
	PasswordEncoder encoder;
	@Mock
	AuthenticationManager authenticationManager;
	@Mock
	JwtService jwtService;
	@Mock
	MappingMethods mappingMethods;

	@InjectMocks
	AppUserService appUserService;

	private final Pageable pageable = PageRequest.of(0, 10);

	private static AppUser user(Long id, String username) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setUsername(username);
		return user;
	}

	// The account every credentials test edits: the stored hash is "hashed", so
	// encoder.matches(raw, "hashed") is what decides whether a password is right.
	private static AppUser john() {
		AppUser john = user(1L, "john");
		john.setEmail("john@email.com");
		john.setPassword("hashed");
		john.setTokenVersion(3);
		return john;
	}

	// =================================================================
	// ====================== GET SINGLE USER ==========================
	// =================================================================

	// The current-user endpoint must use the converter that includes the email.
	// Using the public one would hide the caller's own email on the settings page.
	@Test
	void getCurrentUser_returnsPrivateView_whenUserExists() {
		// Arrange
		AppUser john = user(1L, "john");
		GetCurrentUserResponse response = new GetCurrentUserResponse();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(mappingMethods.convertAppUserEntityToGetCurrentUserResponse(john)).thenReturn(response);

		// Act
		GetCurrentUserResponse result = appUserService.getCurrentUser("john");

		// Assert
		assertSame(response, result);
	}

	// A token for a deleted account must give 404, not an NPE in the mapper.
	@Test
	void getCurrentUser_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.getCurrentUser("ghost"));
		verifyNoInteractions(mappingMethods);
	}

	// Someone else's profile must go through the public converter, which leaves
	// out the email. Using the private one would leak the email to any viewer.
	@Test
	void getUserByUsername_returnsPublicView_whenUserExists() {
		// Arrange
		AppUser john = user(1L, "john");
		GetUserResponse response = new GetUserResponse();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(mappingMethods.convertAppUserEntityToGetUserResponse(john)).thenReturn(response);

		// Act
		GetUserResponse result = appUserService.getUserByUsername("john");

		// Assert
		assertSame(response, result);
	}

	// An unknown username in the URL must be a 404 the profile page can show.
	@Test
	void getUserByUsername_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.getUserByUsername("ghost"));
		verifyNoInteractions(mappingMethods);
	}

	// Catches looking the user up by something other than the id it was given.
	@Test
	void getUserById_returnsPublicView_whenUserExists() {
		// Arrange
		AppUser john = user(1L, "john");
		GetUserResponse response = new GetUserResponse();
		when(appUserRepository.findById(1L)).thenReturn(Optional.of(john));
		when(mappingMethods.convertAppUserEntityToGetUserResponse(john)).thenReturn(response);

		// Act
		GetUserResponse result = appUserService.getUserById(1L);

		// Assert
		assertSame(response, result);
	}

	// An unknown id must be a 404, not a 500 from an empty Optional.
	@Test
	void getUserById_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.getUserById(99L));
		verifyNoInteractions(mappingMethods);
	}

	// =================================================================
	// ========================== USER LISTS ===========================
	// =================================================================

	// Each user must be mapped in order, and the total must survive the mapping.
	// Without the total, the frontend's infinite scroll can't tell when to stop.
	@Test
	void getAllUsers_mapsEveryUserAndKeepsTotal() {
		// Arrange
		AppUser ali = user(1L, "ali");
		AppUser bob = user(2L, "bob");
		GetUserResponse aliResponse = new GetUserResponse();
		GetUserResponse bobResponse = new GetUserResponse();
		// Total 5 on a full page of 2: a mapped page that recounted would say 2.
		// (PageImpl replaces the total itself when a first page isn't full.)
		Pageable firstTwo = PageRequest.of(0, 2);
		when(appUserRepository.findAll(firstTwo)).thenReturn(new PageImpl<>(List.of(ali, bob), firstTwo, 5));
		when(mappingMethods.convertAppUserEntityToGetUserResponse(ali)).thenReturn(aliResponse);
		when(mappingMethods.convertAppUserEntityToGetUserResponse(bob)).thenReturn(bobResponse);

		// Act
		Page<GetUserResponse> result = appUserService.getAllUsers(firstTwo);

		// Assert
		assertEquals(2, result.getContent().size());
		assertSame(aliResponse, result.getContent().get(0));
		assertSame(bobResponse, result.getContent().get(1));
		assertEquals(5, result.getTotalElements());
	}

	// The suggestions list must exclude the caller. Calling findAll instead would
	// show the user themselves as someone to follow.
	@Test
	void getAllUsersExcludingCurrentUser_queriesWithoutCaller() {
		// Arrange
		AppUser bob = user(2L, "bob");
		GetUserResponse bobResponse = new GetUserResponse();
		when(appUserRepository.findByUsernameNot("john", pageable)).thenReturn(new PageImpl<>(List.of(bob)));
		when(mappingMethods.convertAppUserEntityToGetUserResponse(bob)).thenReturn(bobResponse);

		// Act
		Page<GetUserResponse> result = appUserService.getAllUsersExcludingCurrentUser("john", pageable);

		// Assert
		assertEquals(1, result.getContent().size());
		assertSame(bobResponse, result.getContent().get(0));
	}

	// The privacy check must run against the list's owner. Checking anyone else
	// would let a stranger read a private account's followers.
	@Test
	void getAllFollowers_returnsMappedFollowers_whenViewerCanView() {
		// Arrange
		AppUser owner = user(1L, "owner");
		AppUser follower = user(2L, "follower");
		GetUserResponse followerResponse = new GetUserResponse();
		when(appUserRepository.findById(1L)).thenReturn(Optional.of(owner));
		when(followRepository.findFollowersByUserId(1L, pageable)).thenReturn(new PageImpl<>(List.of(follower)));
		when(mappingMethods.convertAppUserEntityToGetUserResponse(follower)).thenReturn(followerResponse);

		// Act
		Page<GetUserResponse> result = appUserService.getAllFollowers(1L, "viewer", pageable);

		// Assert
		assertSame(followerResponse, result.getContent().get(0));
		verify(followService).requireCanView("viewer", owner);
	}

	// When the guard refuses, the list must not even be queried. Querying first
	// and checking later would be a privacy leak waiting for a refactor.
	@Test
	void getAllFollowers_throwsForbidden_whenAccountIsPrivateToViewer() {
		// Arrange
		AppUser owner = user(1L, "owner");
		when(appUserRepository.findById(1L)).thenReturn(Optional.of(owner));
		doThrow(new ForbiddenException("This account is private.")).when(followService)
		      .requireCanView("stranger", owner);

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> appUserService.getAllFollowers(1L, "stranger", pageable));
		verifyNoInteractions(followRepository, mappingMethods);
	}

	// An unknown user id must be a 404, not an empty list that hides the typo.
	@Test
	void getAllFollowers_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.getAllFollowers(99L, "viewer", pageable));
		verifyNoInteractions(followService, followRepository);
	}

	// Followings has its own query. If it called findFollowersByUserId by
	// mistake, the unstubbed call would return null and this test would fail.
	@Test
	void getAllFollowings_returnsMappedFollowings_whenViewerCanView() {
		// Arrange
		AppUser owner = user(1L, "owner");
		AppUser followed = user(3L, "followed");
		GetUserResponse followedResponse = new GetUserResponse();
		when(appUserRepository.findById(1L)).thenReturn(Optional.of(owner));
		when(followRepository.findFollowingsByUserId(1L, pageable)).thenReturn(new PageImpl<>(List.of(followed)));
		when(mappingMethods.convertAppUserEntityToGetUserResponse(followed)).thenReturn(followedResponse);

		// Act
		Page<GetUserResponse> result = appUserService.getAllFollowings(1L, "viewer", pageable);

		// Assert
		assertSame(followedResponse, result.getContent().get(0));
		verify(followService).requireCanView("viewer", owner);
	}

	// Same privacy rule as followers. Catches the guard being dropped from only
	// one of the two endpoints.
	@Test
	void getAllFollowings_throwsForbidden_whenAccountIsPrivateToViewer() {
		// Arrange
		AppUser owner = user(1L, "owner");
		when(appUserRepository.findById(1L)).thenReturn(Optional.of(owner));
		doThrow(new ForbiddenException("This account is private.")).when(followService)
		      .requireCanView("stranger", owner);

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> appUserService.getAllFollowings(1L, "stranger", pageable));
		verifyNoInteractions(followRepository, mappingMethods);
	}

	// An unknown user id must be a 404 before anything else runs.
	@Test
	void getAllFollowings_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.getAllFollowings(99L, "viewer", pageable));
		verifyNoInteractions(followService, followRepository);
	}

	// =================================================================
	// ====================== USERS WHO LIKED POST =====================
	// =================================================================

	// The privacy check must be on the post's author, not the viewer or a liker.
	// The likers use the slim search converter, not the full user one.
	@Test
	void getUsersWhoLikedPost_returnsMappedLikers_whenViewerCanSeeAuthor() {
		// Arrange
		AppUser author = user(1L, "author");
		Post post = new Post();
		post.setAppUser(author);
		AppUser liker = user(2L, "liker");
		SearchUserResponse likerResponse = new SearchUserResponse();
		when(postRepository.findById(10L)).thenReturn(Optional.of(post));
		when(postLikeRepository.findLikersByPostId(10L, pageable)).thenReturn(new PageImpl<>(List.of(liker)));
		when(mappingMethods.convertAppUserEntityToSearchUserResponse(liker)).thenReturn(likerResponse);

		// Act
		Page<SearchUserResponse> result = appUserService.getUsersWhoLikedPost(10L, "viewer", pageable);

		// Assert
		assertSame(likerResponse, result.getContent().get(0));
		verify(followService).requireCanView("viewer", author);
	}

	// A private author's likers are as private as the post itself.
	@Test
	void getUsersWhoLikedPost_throwsForbidden_whenAuthorIsPrivateToViewer() {
		// Arrange
		AppUser author = user(1L, "author");
		Post post = new Post();
		post.setAppUser(author);
		when(postRepository.findById(10L)).thenReturn(Optional.of(post));
		doThrow(new ForbiddenException("This account is private.")).when(followService)
		      .requireCanView("stranger", author);

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> appUserService.getUsersWhoLikedPost(10L, "stranger", pageable));
		verifyNoInteractions(postLikeRepository, mappingMethods);
	}

	// A deleted post must be a 404 rather than an empty list of likers.
	@Test
	void getUsersWhoLikedPost_throwsNotFound_whenPostDoesNotExist() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.getUsersWhoLikedPost(99L, "viewer", pageable));
		verifyNoInteractions(followService, postLikeRepository);
	}

	// =================================================================
	// ====================== UPDATE CREDENTIALS =======================
	// =================================================================

	// The old password is the only proof the caller owns the account. If the
	// check were skipped, a stolen token could take the account over for good.
	@Test
	void updateUserCredentials_throwsBadRequestOnOldPassword_whenOldPasswordIsWrong() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("wrong", "hashed")).thenReturn(false);

		// Act
		BadRequestException e = assertThrows(BadRequestException.class, () -> appUserService.updateUserCredentials(
		      "john", new UpdateCredentialsRequest("new@email.com", null, "wrong", null)));

		// Assert: the field lets the form put the message under "old password"
		assertEquals("oldPassword", e.getField());
		assertEquals("john@email.com", john.getEmail());
		verify(appUserRepository, never()).saveAndFlush(any());
		verifyNoInteractions(jwtService);
	}

	// A token for a deleted account must give 404 before any password work.
	@Test
	void updateUserCredentials_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.updateUserCredentials("ghost",
		      new UpdateCredentialsRequest(null, null, "old", null)));
		verifyNoInteractions(encoder, jwtService);
	}

	// Changing only the email must leave the username, password and token version
	// alone. A wrong token version bump would log the user out of every device.
	@Test
	void updateUserCredentials_updatesEmailOnly_whenOnlyEmailIsSent() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);
		when(appUserRepository.existsByEmail("new@email.com")).thenReturn(false);
		when(jwtService.generateToken(john)).thenReturn("fresh-token");

		// Act
		LoginResponse result = appUserService.updateUserCredentials("john",
		      new UpdateCredentialsRequest("new@email.com", null, "old", null));

		// Assert
		assertEquals("fresh-token", result.getToken());
		assertEquals("john", result.getUsername());
		assertEquals("new@email.com", john.getEmail());
		assertEquals("john", john.getUsername());
		assertEquals("hashed", john.getPassword());
		assertEquals(3, john.getTokenVersion());
		assertNotNull(john.getUpdatedAt());
		verify(appUserRepository).saveAndFlush(john);
	}

	// "JOHN@email.com" is the same mailbox as "john@email.com". Treating it as a
	// change would save a no-op and confuse the user with a success message.
	@Test
	void updateUserCredentials_throwsBadRequestOnEmail_whenNewEmailIsCurrentIgnoringCase() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);

		// Act
		BadRequestException e = assertThrows(BadRequestException.class, () -> appUserService.updateUserCredentials(
		      "john", new UpdateCredentialsRequest("JOHN@email.com", null, "old", null)));

		// Assert
		assertEquals("email", e.getField());
		verify(appUserRepository, never()).existsByEmail(any());
		verify(appUserRepository, never()).saveAndFlush(any());
	}

	// Another account's email must answer 409 up front instead of reaching the
	// unique constraint and returning the less specific race message.
	@Test
	void updateUserCredentials_throwsAlreadyExists_whenNewEmailBelongsToAnotherAccount() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);
		when(appUserRepository.existsByEmail("taken@email.com")).thenReturn(true);

		// Act + Assert
		assertThrows(AlreadyExistsException.class, () -> appUserService.updateUserCredentials("john",
		      new UpdateCredentialsRequest("taken@email.com", null, "old", null)));
		assertEquals("john@email.com", john.getEmail());
		verify(appUserRepository, never()).saveAndFlush(any());
		verifyNoInteractions(jwtService);
	}

	/*
	 * After a rename the response needs a token for the NEW username. john is
	 * mutated in place, so the answer reads the username when generateToken runs; a
	 * token made too early is "token-for-john".
	 */
	@Test
	void updateUserCredentials_returnsTokenForNewName_whenUsernameChanges() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);
		when(appUserRepository.existsByUsername("johnny_new")).thenReturn(false);
		when(jwtService.generateToken(john)).thenAnswer(
		      inv -> "token-for-" + inv.<AppUser>getArgument(0).getUsername());

		// Act
		LoginResponse result = appUserService.updateUserCredentials("john",
		      new UpdateCredentialsRequest(null, "johnny_new", "old", null));

		// Assert
		assertEquals("token-for-johnny_new", result.getToken());
		assertEquals("johnny_new", result.getUsername());
		assertEquals("john@email.com", john.getEmail());
		verify(appUserRepository).saveAndFlush(john);
	}

	// Usernames are compared exactly. Resubmitting the current one is a no-op the
	// form should flag, not a 409 against the user's own account.
	@Test
	void updateUserCredentials_throwsBadRequestOnUsername_whenNewUsernameIsCurrent() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);

		// Act
		BadRequestException e = assertThrows(BadRequestException.class, () -> appUserService.updateUserCredentials(
		      "john", new UpdateCredentialsRequest(null, "john", "old", null)));

		// Assert
		assertEquals("username", e.getField());
		verify(appUserRepository, never()).existsByUsername(any());
		verify(appUserRepository, never()).saveAndFlush(any());
	}

	// Taking another user's name must fail before the rename is saved.
	@Test
	void updateUserCredentials_throwsAlreadyExists_whenNewUsernameIsTaken() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);
		when(appUserRepository.existsByUsername("taken_name")).thenReturn(true);

		// Act + Assert
		assertThrows(AlreadyExistsException.class, () -> appUserService.updateUserCredentials("john",
		      new UpdateCredentialsRequest(null, "taken_name", "old", null)));
		assertEquals("john", john.getUsername());
		verify(appUserRepository, never()).saveAndFlush(any());
	}

	/*
	 * A password change stores the new hash and bumps the token version, logging out
	 * every other device. Two encoder.matches stubs: the old password must match,
	 * the new one must not.
	 */
	@Test
	void updateUserCredentials_storesNewHashAndBumpsTokenVersion_whenPasswordChanges() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);
		when(encoder.matches("newpass123", "hashed")).thenReturn(false);
		when(encoder.encode("newpass123")).thenReturn("new-hash");
		when(jwtService.generateToken(john)).thenReturn("fresh-token");

		// Act
		LoginResponse result = appUserService.updateUserCredentials("john",
		      new UpdateCredentialsRequest(null, null, "old", "newpass123"));

		// Assert
		assertEquals("fresh-token", result.getToken());
		assertEquals("new-hash", john.getPassword());
		assertEquals(4, john.getTokenVersion());
		verify(appUserRepository).saveAndFlush(john);
	}

	// Setting the same password again must be refused, and must not bump the
	// token version (which would log out every device for nothing).
	@Test
	void updateUserCredentials_throwsBadRequestOnNewPassword_whenNewPasswordIsCurrent() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		// One stub covers both checks: the old and the new password are the same
		// text, and both are compared against the same stored hash.
		when(encoder.matches("samepass1", "hashed")).thenReturn(true);

		// Act
		BadRequestException e = assertThrows(BadRequestException.class, () -> appUserService.updateUserCredentials(
		      "john", new UpdateCredentialsRequest(null, null, "samepass1", "samepass1")));

		// Assert
		assertEquals("newPassword", e.getField());
		assertEquals(3, john.getTokenVersion());
		verify(encoder, never()).encode(any());
		verify(appUserRepository, never()).saveAndFlush(any());
	}

	// Blank fields mean "unchanged". If hasText were swapped for a null check,
	// "   " would be saved as the new email/username, or hashed as a password.
	@Test
	void updateUserCredentials_changesNothing_whenOptionalFieldsAreBlank() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);
		when(jwtService.generateToken(john)).thenReturn("fresh-token");

		// Act
		appUserService.updateUserCredentials("john", new UpdateCredentialsRequest("  ", "", "old", " "));

		// Assert
		assertEquals("john@email.com", john.getEmail());
		assertEquals("john", john.getUsername());
		assertEquals("hashed", john.getPassword());
		assertEquals(3, john.getTokenVersion());
		verify(encoder, never()).encode(any());
	}

	/*
	 * Replays a race: existsByUsername passed, then another request took
	 * "johnny_new" before this flush. Still a 409, and no token for a rename that
	 * never happened.
	 */
	@Test
	void updateUserCredentials_throwsAlreadyExists_whenUniqueConstraintFailsOnSave() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);
		when(appUserRepository.existsByUsername("johnny_new")).thenReturn(false);
		when(appUserRepository.saveAndFlush(john)).thenThrow(
		      new DataIntegrityViolationException("update failed", new SQLException("duplicate key", "23505")));

		// Act + Assert
		assertThrows(AlreadyExistsException.class, () -> appUserService.updateUserCredentials("john",
		      new UpdateCredentialsRequest(null, "johnny_new", "old", null)));
		verifyNoInteractions(jwtService);
	}

	// Only a unique violation means "taken". Any other integrity error must pass
	// through untouched so it surfaces as the real problem, not a fake 409.
	@Test
	void updateUserCredentials_rethrowsOriginal_whenSaveFailsForAnotherIntegrityReason() {
		// Arrange
		AppUser john = john();
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("old", "hashed")).thenReturn(true);
		DataIntegrityViolationException original = new DataIntegrityViolationException("update failed",
		      new SQLException("fk violation", "23503"));
		when(appUserRepository.saveAndFlush(john)).thenThrow(original);

		// Act
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
		      () -> appUserService.updateUserCredentials("john", new UpdateCredentialsRequest(null, null, "old", null)));

		// Assert
		assertSame(original, e);
		verifyNoInteractions(jwtService);
	}

	// =================================================================
	// ======================== UPDATE PROFILE =========================
	// =================================================================

	// A bio-only edit must save the bio and never touch the picture tables.
	@Test
	void updateUserProfileWithUpload_savesBioOnly_whenNoImageIsSent() {
		// Arrange
		AppUser john = user(1L, "john");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));

		// Act
		appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest("hello"), null);

		// Assert
		assertEquals("hello", john.getBioText());
		assertNotNull(john.getUpdatedAt());
		verify(appUserRepository).save(john);
		verifyNoInteractions(imageUploadValidator, imageStorage, imageCleanup);
	}

	// A null bio means the field wasn't sent (picture-only upload). Treating it
	// as "clear" would wipe the bio every time someone changes their picture.
	@Test
	void updateUserProfileWithUpload_keepsBio_whenBioIsNull() {
		// Arrange
		AppUser john = user(1L, "john");
		john.setBioText("old bio");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));

		// Act
		appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest(null), null);

		// Assert
		assertEquals("old bio", john.getBioText());
		verify(appUserRepository).save(john);
	}

	// A blank bio clears it and is stored as null, so the profile shows "No bio
	// available" instead of an empty line of spaces.
	@Test
	void updateUserProfileWithUpload_clearsBioToNull_whenBioIsBlank() {
		// Arrange
		AppUser john = user(1L, "john");
		john.setBioText("old bio");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));

		// Act
		appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest("   "), null);

		// Assert
		assertNull(john.getBioText());
		verify(appUserRepository).save(john);
	}

	// Browsers send an empty file part when no file is picked. That must count
	// as "no image", or the validator would reject a plain bio edit.
	@Test
	void updateUserProfileWithUpload_treatsEmptyFileAsNoImage() {
		// Arrange
		AppUser john = user(1L, "john");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		MockMultipartFile empty = new MockMultipartFile("profileImage", "", "application/octet-stream", new byte[0]);

		// Act
		appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest("hello"), empty);

		// Assert
		assertNull(john.getProfilePictureKey());
		verify(appUserRepository).save(john);
		verifyNoInteractions(imageUploadValidator, imageStorage, imageCleanup);
	}

	/*
	 * First upload stores the object under a new avatars/ key. The client claims
	 * "text/plain" while the validator detects "image/png" from the bytes; the stored
	 * type and the key's extension must be the detected ones. With no old key there
	 * is nothing to delete after commit.
	 */
	@Test
	void updateUserProfileWithUpload_storesNewPictureWithDetectedType_whenUserHasNone() {
		// Arrange
		AppUser john = user(1L, "john");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		byte[] bytes = {1, 2, 3, 4};
		MockMultipartFile image = new MockMultipartFile("profileImage", "me.png", "text/plain", bytes);
		// anyString(): the message wording is not what this test is about
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/png");

		// Act
		appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest(null), image);

		// Assert
		ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
		verify(imageStorage).put(key.capture(), eq(bytes), eq("image/png"));
		assertThat(key.getValue()).matches("avatars/[0-9a-f-]{36}\\.png");
		assertEquals(key.getValue(), john.getProfilePictureKey());
		verify(imageCleanup).deleteOnRollback(key.getValue());
		verify(imageCleanup, never()).deleteAfterCommit(any());
		verify(appUserRepository).save(john);
	}

	// A new picture gets a new key, so the old object is never overwritten; it goes
	// only once the swap has committed.
	@Test
	void updateUserProfileWithUpload_replacesPicture_andDeletesOldAfterCommit() {
		// Arrange
		AppUser john = user(1L, "john");
		john.setProfilePictureKey("avatars/old.png");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		byte[] bytes = {9, 9};
		MockMultipartFile image = new MockMultipartFile("profileImage", "new.webp", "image/webp", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/webp");

		// Act
		appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest(null), image);

		// Assert
		String newKey = john.getProfilePictureKey();
		assertThat(newKey).matches("avatars/[0-9a-f-]{36}\\.webp");
		verify(imageStorage).put(newKey, bytes, "image/webp");
		verify(imageCleanup).deleteOnRollback(newKey);
		verify(imageCleanup).deleteAfterCommit("avatars/old.png");
		verify(appUserRepository).save(john);
	}

	// Storage down must fail the request with the user unsaved, not save a key
	// that points at nothing.
	@Test
	void updateUserProfileWithUpload_savesNothing_whenStorageFails() {
		// Arrange
		AppUser john = user(1L, "john");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		byte[] bytes = {1, 2};
		MockMultipartFile image = new MockMultipartFile("profileImage", "me.png", "image/png", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/png");
		doThrow(new StorageException("down", null)).when(imageStorage).put(anyString(), any(), anyString());

		// Act + Assert
		assertThrows(StorageException.class,
		      () -> appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest(null), image));
		assertNull(john.getProfilePictureKey());
		verify(appUserRepository, never()).save(any());
		verifyNoInteractions(imageCleanup);
	}

	// A rejected file must save nothing: no key on the user, no stored object.
	// Otherwise the profile would point at an image that isn't there.
	@Test
	void updateUserProfileWithUpload_throwsBadRequest_whenImageTypeIsNotAllowed() {
		// Arrange
		AppUser john = user(1L, "john");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		byte[] bytes = {0x25, 0x50, 0x44, 0x46}; // "%PDF"
		MockMultipartFile image = new MockMultipartFile("profileImage", "cv.pdf", "image/png", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenThrow(
		      new BadRequestException("The uploaded profile picture must be a JPEG, PNG, GIF or WebP image."));

		// Act + Assert
		assertThrows(BadRequestException.class,
		      () -> appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest(null), image));
		assertNull(john.getProfilePictureKey());
		verify(appUserRepository, never()).save(any());
		verifyNoInteractions(imageStorage, imageCleanup);
	}

	// An unreadable upload must fail loudly with the IOException kept as the
	// cause, rather than saving a user flagged with a picture it doesn't have.
	@Test
	void updateUserProfileWithUpload_wrapsIOException_whenImageCannotBeRead() throws IOException {
		// Arrange
		AppUser john = user(1L, "john");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		// A mock, because MockMultipartFile.getBytes() can't be made to fail
		MultipartFile broken = mock(MultipartFile.class);
		when(broken.isEmpty()).thenReturn(false);
		IOException ioError = new IOException("stream closed");
		when(broken.getBytes()).thenThrow(ioError);

		// Act
		RuntimeException e = assertThrows(RuntimeException.class,
		      () -> appUserService.updateUserProfileWithUpload("john", new UpdateProfileRequest(null), broken));

		// Assert
		assertInstanceOf(IOException.class, e.getCause());
		assertSame(ioError, e.getCause());
		verify(appUserRepository, never()).save(any());
		verifyNoInteractions(imageUploadValidator, imageStorage, imageCleanup);
	}

	// A token for a deleted account must give 404, not save a ghost profile.
	@Test
	void updateUserProfileWithUpload_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class,
		      () -> appUserService.updateUserProfileWithUpload("ghost", new UpdateProfileRequest("hi"), null));
		verify(appUserRepository, never()).save(any());
		verifyNoInteractions(imageStorage, imageCleanup);
	}

	// =================================================================
	// ==================== TOGGLE ACCOUNT STATUS ======================
	// =================================================================

	// Going private keeps existing followers and has no requests to accept, so
	// the follow service must not be touched. Catches the two branches swapped.
	@Test
	void toggleAccountStatus_returnsPrivate_whenUserIsPublic() {
		// Arrange
		AppUser ali = new AppUser();
		ali.setUsername("ali");
		ali.setAccountStatus(AccountStatus.PUBLIC);

		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));

		// Act
		AccountStatus changedStatus = appUserService.toggleAccountStatus("ali");

		// Assert
		assertEquals(AccountStatus.PRIVATE, changedStatus);
		verify(appUserRepository).save(ali);
		verifyNoInteractions(followService);
	}

	// Going public must accept every pending request. Otherwise those requesters
	// would be stuck "Requested" on an account that no longer approves anyone.
	@Test
	void toggleAccountStatus_returnsPublicAndAcceptsPendingRequests_whenUserIsPrivate() {
		// Arrange
		AppUser ali = new AppUser();
		ali.setAccountStatus(AccountStatus.PRIVATE);
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));

		// Act
		AccountStatus changedStatus = appUserService.toggleAccountStatus("ali");

		// Assert
		assertEquals(AccountStatus.PUBLIC, changedStatus);
		verify(appUserRepository).save(ali);
		verify(followService).acceptAllPendingRequests(ali);
	}

	// An unknown caller must be a 404 with nothing saved.
	@Test
	void toggleAccountStatus_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("xd")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.toggleAccountStatus("xd"));
		verify(appUserRepository, never()).save(any());
		verifyNoInteractions(followService);
	}

	// =================================================================
	// ========================== DELETE USER ==========================
	// =================================================================

	/*
	 * The right password deletes the account. The image keys are read first, while
	 * the posts still exist; notification cleanup comes next, since its subqueries
	 * look up the account's posts, comments and replies, which the delete removes.
	 * Every object the account owns (post images and the avatar) goes after commit.
	 */
	@Test
	void deleteUser_deletesEveryObjectTheAccountOwns_afterCommit() {
		// Arrange
		AppUser john = new AppUser();
		john.setId(7L);
		john.setUsername("john");
		john.setPassword("hashed");
		john.setProfilePictureKey("avatars/j.png");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("password123", "hashed")).thenReturn(true);
		when(postRepository.findImageKeysByAppUserId(7L)).thenReturn(List.of("posts/a.png", "posts/b.png"));

		// Act
		appUserService.deleteUser("john", "password123");

		// Assert
		InOrder order = inOrder(postRepository, notificationService, appUserRepository);
		order.verify(postRepository).findImageKeysByAppUserId(7L);
		order.verify(notificationService).deleteAllForAccount(7L);
		order.verify(appUserRepository).deleteAccountById(7L);
		@SuppressWarnings("unchecked")
		ArgumentCaptor<Collection<String>> keys = ArgumentCaptor.forClass(Collection.class);
		verify(imageCleanup).deleteAllAfterCommit(keys.capture());
		assertThat(keys.getValue()).containsExactlyInAnyOrder("posts/a.png", "posts/b.png", "avatars/j.png");
	}

	// A stolen token alone must not be enough to delete the account.
	@Test
	void deleteUser_throwsForbidden_whenUserPassesIncorrectPassword() {
		// Arrange
		AppUser john = new AppUser();
		john.setUsername("john");
		john.setPassword("hashed");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("wrong-password", "hashed")).thenReturn(false);

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> appUserService.deleteUser("john", "wrong-password"));

		verify(appUserRepository, never()).deleteAccountById(any());
		verifyNoInteractions(notificationService, imageCleanup);
	}

	// An unknown user must be a 404 before any password work.
	@Test
	void deleteUser_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.deleteUser("john", "whatever"));
		verifyNoInteractions(encoder);
		verify(appUserRepository, never()).deleteAccountById(any());
		verifyNoInteractions(notificationService);
	}

	// =================================================================
	// ============================= LOGIN =============================
	// =================================================================

	// The token must be built from the AppUser inside the authenticated
	// principal. The stub only matches a token carrying exactly "john" and
	// "password123" (the token class has equals), so swapped arguments fail.
	@Test
	void loginUser_userLogsIn_whenCredentialsAreCorrect() {
		// Arrange
		AppUser john = new AppUser();
		john.setUsername("john");
		AppUserPrincipal principal = new AppUserPrincipal(john);
		Authentication authenticated = new UsernamePasswordAuthenticationToken(principal, null);

		when(authenticationManager.authenticate(
		      new UsernamePasswordAuthenticationToken("john", "password123"))).thenReturn(authenticated);
		when(jwtService.generateToken(john)).thenReturn("fake-jwt");

		// Act
		LoginResponse result = appUserService.login(new LoginRequest("john", "password123"));

		// Assert
		assertEquals("john", result.getUsername());
		assertEquals("fake-jwt", result.getToken());
	}

	// Any authentication failure must be a generic 401, so the response never
	// reveals whether the username exists.
	@Test
	void loginUser_userLoginFails_whenCredentialsAreIncorrect() {
		// Arrange
		when(authenticationManager.authenticate(
		      new UsernamePasswordAuthenticationToken("john", "password123"))).thenThrow(
		            new BadCredentialsException("Bad credentials"));

		// Act + Assert
		assertThrows(UnauthorizedException.class, () -> appUserService.login(new LoginRequest("john", "password123")));
		verifyNoInteractions(jwtService);
	}

	// =================================================================
	// ============================ Sign Up ============================
	// =================================================================

	// Two objects on purpose: the mapper's output (no id) and the DB's result (has
	// id). The response mapper only answers for `saved`, so mapping the pre-save
	// entity would return null and fail the assertSame.
	@Test
	void signUpUser_userSignUpSuccess_whenUsernameAndEmailAreUnique() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		AppUser john = new AppUser(); // what the mapper builds (no id yet)
		AppUser saved = new AppUser(); // what the DB hands back (has an id)
		saved.setId(1L);
		SignUpResponse response = new SignUpResponse();
		when(appUserRepository.existsByUsername("john")).thenReturn(false);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(false);
		when(mappingMethods.convertSignUpRequestToAppUserEntity(request)).thenReturn(john);
		when(appUserRepository.saveAndFlush(john)).thenReturn(saved);
		when(mappingMethods.convertAppUserEntityToSignUpResponse(saved)).thenReturn(response);

		// Act
		SignUpResponse result = appUserService.signUp(request);

		// Assert
		assertSame(response, result);
	}

	// Both conflicts must be reported together, in form order, so the user can
	// fix both fields at once instead of resubmitting to find the second one.
	@Test
	void signUpUser_userSignUpFailure_whenUsernameAndEmailAreNotUnique() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		when(appUserRepository.existsByUsername("john")).thenReturn(true);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(true);

		// Act
		ConflictException e = assertThrows(ConflictException.class, () -> appUserService.signUp(request));
		// Assert
		List<FieldViolation> violations = e.getViolations();
		assertEquals(2, violations.size());
		assertEquals("username", violations.get(0).getField());
		assertEquals("email", violations.get(1).getField());

		verify(appUserRepository, never()).saveAndFlush(any());
		verifyNoInteractions(mappingMethods);
	}

	// A taken username alone must report only that field. existsByEmail is left
	// unstubbed, so it returns false.
	@Test
	void signUpUser_userSignUpFailure_whenUsernameIsNotUnique() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		when(appUserRepository.existsByUsername("john")).thenReturn(true);

		// Act
		ConflictException e = assertThrows(ConflictException.class, () -> appUserService.signUp(request));
		// Assert
		List<FieldViolation> violations = e.getViolations();
		assertEquals(1, violations.size());
		assertEquals("username", violations.get(0).getField());

		verify(appUserRepository, never()).saveAndFlush(any());
		verifyNoInteractions(mappingMethods);
	}

	// Replays a race: both exists checks passed, then another request inserted
	// "john" before this flush. The unique violation must still be a 409.
	@Test
	void signUp_throwsAlreadyExists_whenUniqueConstraintFailsOnSave() {
		// Arrange: the checks pass, but another request inserted "john" in between
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		AppUser john = new AppUser();
		when(appUserRepository.existsByUsername("john")).thenReturn(false);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(false);
		when(mappingMethods.convertSignUpRequestToAppUserEntity(request)).thenReturn(john);

		SQLException duplicate = new SQLException("duplicate key", "23505");
		when(appUserRepository.saveAndFlush(john)).thenThrow(
		      new DataIntegrityViolationException("insert failed", duplicate));

		// Act + Assert
		assertThrows(AlreadyExistsException.class, () -> appUserService.signUp(request));
	}

	// A foreign key error is a different problem from "already taken". If the
	// service reported it as AlreadyExists, the user would see a misleading message.
	@Test
	void signUp_rethrowsOriginal_whenSaveFailsForAnotherIntegrityReason() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		AppUser john = new AppUser();
		when(appUserRepository.existsByUsername("john")).thenReturn(false);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(false);
		when(mappingMethods.convertSignUpRequestToAppUserEntity(request)).thenReturn(john);

		SQLException fkError = new SQLException("fk violation", "23503");
		DataIntegrityViolationException original = new DataIntegrityViolationException("insert failed", fkError);
		when(appUserRepository.saveAndFlush(john)).thenThrow(original);

		// Act
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
		      () -> appUserService.signUp(request));

		// Assert: passed through untouched, not wrapped
		assertSame(original, e);
	}

	// A taken email alone must report only the email field, not a username
	// conflict the user can't fix.
	@Test
	void signUp_throwsConflictOnEmailOnly_whenOnlyEmailIsTaken() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		when(appUserRepository.existsByUsername("john")).thenReturn(false);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(true);

		// Act
		ConflictException e = assertThrows(ConflictException.class, () -> appUserService.signUp(request));

		// Assert
		List<FieldViolation> violations = e.getViolations();
		assertEquals(1, violations.size());
		assertEquals("email", violations.get(0).getField());

		verify(appUserRepository, never()).saveAndFlush(any());
		verifyNoInteractions(mappingMethods);
	}
}
