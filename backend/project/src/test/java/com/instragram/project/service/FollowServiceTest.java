package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.follow.response.FollowRequestResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.enums.FollowRequestStatus;
import com.instragram.project.enums.NotificationType;
import com.instragram.project.exception.AlreadyExistsException;
import com.instragram.project.exception.BadRequestException;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.FollowRequest;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.FollowRepository;
import com.instragram.project.repository.FollowRequestRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

/**
 * Every collaborator is a mock. {@link MappingMethods} is mocked, so these tests
 * only check which entity reaches which converter; its real code is tested in
 * {@code MappingMethodsTest}. {@link NotificationService} is mocked and its own
 * rules are tested in {@code NotificationServiceTest}; here the tests only check
 * which notification calls FollowService makes.
 * <p>
 * The cast: ali (id 1) is the one who follows or requests, bob (id 2) is the one
 * followed. The ids differ on purpose. deleteFollowNotification takes
 * (recipientId, senderId) as two bare Longs, so swapped arguments would still
 * compile, and only distinct ids make such a test fail.
 * <p>
 * The insert/delete repository methods return how many rows they touched. The
 * service relies on that count instead of an exists-check, so a concurrent
 * request that got there first is replayed here by stubbing a count of 0.
 */
@ExtendWith(MockitoExtension.class)
class FollowServiceTest {

	@Mock
	FollowRepository followRepository;
	@Mock
	AppUserRepository appUserRepository;
	@Mock
	FollowRequestRepository followRequestRepository;
	@Mock
	MappingMethods mappingMethods;
	@Mock
	NotificationService notificationService;

	@InjectMocks
	FollowService followService;

	private final Pageable pageable = PageRequest.of(0, 10);

	private AppUser ali;
	private AppUser bob;

	@BeforeEach
	void setUp() {
		ali = user(1L, "ali", AccountStatus.PUBLIC);
		bob = user(2L, "bob", AccountStatus.PUBLIC);
	}

	private static AppUser user(Long id, String username, AccountStatus status) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setUsername(username);
		user.setAccountStatus(status);
		return user;
	}

	// ali asks to follow bob; the request is still waiting for bob
	private FollowRequest pendingRequestFromAliToBob() {
		FollowRequest request = new FollowRequest();
		request.setId(5L);
		request.setRequester(ali);
		request.setTarget(bob);
		request.setStatus(FollowRequestStatus.PENDING);
		return request;
	}

	private void bothUsersExist() {
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
	}

	// =================================================================
	// ========================= TOGGLE FOLLOW =========================
	// =================================================================

	// A follow that already exists is removed, and so is its "started following
	// you" notification. The insert paths must not run as well, or the toggle
	// would immediately re-follow.
	@Test
	void toggleFollow_unfollowsAndDeletesNotification_whenAlreadyFollowing() {
		// Arrange
		bothUsersExist();
		when(followRepository.deleteByFollowerAndFollowing(ali, bob)).thenReturn(1);

		// Act
		followService.toggleFollow("ali", "bob");

		// Assert: recipient is bob (2), sender is ali (1)
		verify(notificationService).deleteFollowNotification(2L, 1L, NotificationType.FOLLOW);
		verify(followRepository, never()).insertIfAbsent(anyLong(), anyLong());
		verifyNoInteractions(followRequestRepository);
		verify(notificationService, never()).createNotification(any(), any(), any(), any());
	}

	// A public account is followed straight away and bob is told. A request row
	// here would leave ali "Requested" on an account that never approves anyone.
	@Test
	void toggleFollow_followsAndNotifies_whenTargetIsPublic() {
		// Arrange
		bothUsersExist();
		when(followRepository.deleteByFollowerAndFollowing(ali, bob)).thenReturn(0);
		when(followRepository.insertIfAbsent(1L, 2L)).thenReturn(1);

		// Act
		followService.toggleFollow("ali", "bob");

		// Assert
		verify(notificationService).createNotification(bob, ali, NotificationType.FOLLOW, null);
		verifyNoInteractions(followRequestRepository);
	}

	/*
	 * Replays a double click: two "follow" requests both found nothing to
	 * delete, the other one inserted first, so this one inserts 0 rows. It must
	 * not send a second "started following you" notification.
	 */
	@Test
	void toggleFollow_sendsNoSecondNotification_whenConcurrentFollowInsertedFirst() {
		// Arrange
		bothUsersExist();
		when(followRepository.deleteByFollowerAndFollowing(ali, bob)).thenReturn(0);
		when(followRepository.insertIfAbsent(1L, 2L)).thenReturn(0);

		// Act
		followService.toggleFollow("ali", "bob");

		// Assert
		verifyNoInteractions(notificationService);
	}

	// A private account gets a request instead of a follow. Inserting the follow
	// directly would hand ali bob's private posts without bob's approval.
	@Test
	void toggleFollow_sendsRequestAndNotifies_whenTargetIsPrivate() {
		// Arrange
		bob.setAccountStatus(AccountStatus.PRIVATE);
		bothUsersExist();
		when(followRepository.deleteByFollowerAndFollowing(ali, bob)).thenReturn(0);
		when(followRequestRepository.insertPendingIfAbsent(1L, 2L)).thenReturn(1);

		// Act
		followService.toggleFollow("ali", "bob");

		// Assert
		verify(notificationService).createNotification(bob, ali, NotificationType.FOLLOW_REQUEST_SENT, null);
		verify(followRepository, never()).insertIfAbsent(anyLong(), anyLong());
	}

	// The partial unique index allows one PENDING request per pair, so 0 rows
	// means one is already waiting. That's a 409, and bob is not notified twice.
	@Test
	void toggleFollow_throwsAlreadyExists_whenRequestAlreadyPending() {
		// Arrange
		bob.setAccountStatus(AccountStatus.PRIVATE);
		bothUsersExist();
		when(followRepository.deleteByFollowerAndFollowing(ali, bob)).thenReturn(0);
		when(followRequestRepository.insertPendingIfAbsent(1L, 2L)).thenReturn(0);

		// Act + Assert
		assertThrows(AlreadyExistsException.class, () -> followService.toggleFollow("ali", "bob"));
		verifyNoInteractions(notificationService);
	}

	// Following yourself must be refused before any row is touched, or a user
	// could inflate their own follower count.
	@Test
	void toggleFollow_throwsBadRequest_whenFollowingSelf() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));

		// Act + Assert
		assertThrows(BadRequestException.class, () -> followService.toggleFollow("ali", "ali"));
		verifyNoInteractions(followRepository, followRequestRepository, notificationService);
	}

	// Following a deleted account must be a 404, not a row pointing at nobody.
	@Test
	void toggleFollow_throwsNotFound_whenTargetDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.toggleFollow("ali", "ghost"));
		verifyNoInteractions(followRepository, followRequestRepository, notificationService);
	}

	// =================================================================
	// ===================== RESPOND TO REQUEST ========================
	// =================================================================

	/*
	 * Accepting does four things, and each one going missing is a different
	 * bug: no follow row (ali still can't see bob), status left PENDING (bob
	 * could accept again), the "requested to follow you" notification left in
	 * bob's inbox, or ali never told she was accepted.
	 */
	@Test
	void respondToFollowRequest_createsFollowAndNotifies_whenAccepted() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		when(followRequestRepository.findById(5L)).thenReturn(Optional.of(request));

		// Act
		followService.respondToFollowRequest(5L, "bob", true);

		// Assert
		assertEquals(FollowRequestStatus.ACCEPTED, request.getStatus());
		verify(followRepository).insertIfAbsent(1L, 2L);
		verify(followRequestRepository).save(request);
		verify(notificationService).deleteFollowNotification(2L, 1L, NotificationType.FOLLOW_REQUEST_SENT);
		verify(notificationService).createNotification(ali, bob, NotificationType.FOLLOW_REQUEST_ACCEPTED, null);
	}

	// Declining clears bob's inbox but tells ali nothing (no "you were rejected"
	// notification) and creates no follow.
	@Test
	void respondToFollowRequest_marksDeclinedSilently_whenDeclined() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		when(followRequestRepository.findById(5L)).thenReturn(Optional.of(request));

		// Act
		followService.respondToFollowRequest(5L, "bob", false);

		// Assert
		assertEquals(FollowRequestStatus.DECLINED, request.getStatus());
		verify(followRequestRepository).save(request);
		verify(notificationService).deleteFollowNotification(2L, 1L, NotificationType.FOLLOW_REQUEST_SENT);
		verify(notificationService, never()).createNotification(any(), any(), any(), any());
		verifyNoInteractions(followRepository);
	}

	// Only the target may answer. Without this check, ali could accept her own
	// request to a private account and read its posts.
	@Test
	void respondToFollowRequest_throwsForbidden_whenCallerIsNotTarget() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		when(followRequestRepository.findById(5L)).thenReturn(Optional.of(request));

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> followService.respondToFollowRequest(5L, "ali", true));
		assertEquals(FollowRequestStatus.PENDING, request.getStatus());
		verify(followRequestRepository, never()).save(any());
		verifyNoInteractions(followRepository, notificationService);
	}

	// A declined request must not be flipped to accepted later, e.g. from an old
	// notification still on screen.
	@Test
	void respondToFollowRequest_throwsBadRequest_whenAlreadyDeclined() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		request.setStatus(FollowRequestStatus.DECLINED);
		when(followRequestRepository.findById(5L)).thenReturn(Optional.of(request));

		// Act + Assert
		assertThrows(BadRequestException.class, () -> followService.respondToFollowRequest(5L, "bob", true));
		assertEquals(FollowRequestStatus.DECLINED, request.getStatus());
		verify(followRequestRepository, never()).save(any());
		verifyNoInteractions(followRepository, notificationService);
	}

	// A cancelled (deleted) request must be a 404, not an NPE.
	@Test
	void respondToFollowRequest_throwsNotFound_whenRequestDoesNotExist() {
		// Arrange
		when(followRequestRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.respondToFollowRequest(99L, "bob", true));
		verifyNoInteractions(followRepository, notificationService);
	}

	// =================================================================
	// ======================== CANCEL REQUEST =========================
	// =================================================================

	// Cancelling deletes the pending row and takes the notification out of bob's
	// inbox, so he isn't left with a request he can't answer.
	@Test
	void cancelFollowRequest_deletesRequestAndNotification_whenPending() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		when(followRequestRepository.findById(5L)).thenReturn(Optional.of(request));
		when(followRequestRepository.deleteByIdAndStatus(5L, FollowRequestStatus.PENDING)).thenReturn(1);

		// Act
		followService.cancelFollowRequest(5L, "ali");

		// Assert
		verify(notificationService).deleteFollowNotification(2L, 1L, NotificationType.FOLLOW_REQUEST_SENT);
	}

	// Only the requester may cancel. Otherwise anyone who learned a request id
	// could delete other people's requests.
	@Test
	void cancelFollowRequest_throwsForbidden_whenCallerIsNotRequester() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		when(followRequestRepository.findById(5L)).thenReturn(Optional.of(request));

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> followService.cancelFollowRequest(5L, "bob"));
		verify(followRequestRepository, never()).deleteByIdAndStatus(anyLong(), any());
		verifyNoInteractions(notificationService);
	}

	/*
	 * The PENDING check lives inside the delete query, so 0 rows means bob
	 * answered first, even if the row read a moment earlier still said
	 * PENDING (that is the race this replays: the request object below is
	 * PENDING, the delete finds nothing). The notification must stay put: after
	 * a decline it could belong to a newer pending request between the same
	 * two users.
	 */
	@Test
	void cancelFollowRequest_throwsBadRequest_whenNoLongerPending() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		when(followRequestRepository.findById(5L)).thenReturn(Optional.of(request));
		when(followRequestRepository.deleteByIdAndStatus(5L, FollowRequestStatus.PENDING)).thenReturn(0);

		// Act + Assert
		assertThrows(BadRequestException.class, () -> followService.cancelFollowRequest(5L, "ali"));
		verifyNoInteractions(notificationService);
	}

	// Cancelling twice (the second after the row is gone) must be a 404.
	@Test
	void cancelFollowRequest_throwsNotFound_whenRequestDoesNotExist() {
		// Arrange
		when(followRequestRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.cancelFollowRequest(99L, "ali"));
		verifyNoInteractions(notificationService);
	}

	// =================================================================
	// ======================== REQUEST LISTS ==========================
	// =================================================================

	// The inbox lists PENDING requests for the caller's id. The stub only
	// answers for (2, PENDING), so listing declined ones or another user's
	// requests would return null and fail.
	@Test
	void getAllPendingIncomingRequests_mapsPendingRequestsForTarget() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		FollowRequestResponse response = new FollowRequestResponse();
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		Page<FollowRequest> inbox = new PageImpl<>(List.of(request));
		when(followRequestRepository.findAllByTargetIdAndStatus(2L, FollowRequestStatus.PENDING, pageable)).thenReturn(
		      inbox);
		when(mappingMethods.convertFollowRequestToResponse(request)).thenReturn(response);

		// Act
		Page<FollowRequestResponse> result = followService.getAllPendingIncomingRequests("bob", pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// An unknown user must be a 404, not an empty inbox.
	@Test
	void getAllPendingIncomingRequests_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.getAllPendingIncomingRequests("ghost", pageable));
		verifyNoInteractions(followRequestRepository);
	}

	// Outgoing is keyed on the requester. Catches the incoming query being
	// reused, which would show ali the requests sent TO her.
	@Test
	void getAllOutgoingRequests_mapsPendingRequestsFromRequester() {
		// Arrange
		FollowRequest request = pendingRequestFromAliToBob();
		FollowRequestResponse response = new FollowRequestResponse();
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		Page<FollowRequest> sent = new PageImpl<>(List.of(request));
		when(followRequestRepository.findAllByRequesterIdAndStatus(1L, FollowRequestStatus.PENDING, pageable)).thenReturn(
		      sent);
		when(mappingMethods.convertFollowRequestToResponse(request)).thenReturn(response);

		// Act
		Page<FollowRequestResponse> result = followService.getAllOutgoingRequests("ali", pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// An unknown user must be a 404, not an empty list.
	@Test
	void getAllOutgoingRequests_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.getAllOutgoingRequests("ghost", pageable));
		verifyNoInteractions(followRequestRepository);
	}

	// =================================================================
	// ============================ COUNTS =============================
	// =================================================================
	// Each count stubs one specific query. Calling its mirror image (followers
	// vs following, incoming vs outgoing) would leave that stub unused, which
	// strict stubs reports as a failure.

	// "Following" counts the rows where the user is the follower.
	@Test
	void getFollowingCount_countsRowsWhereUserIsFollower() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(followRepository.countByFollower(ali)).thenReturn(7L);

		// Act + Assert
		assertEquals(7L, followService.getFollowingCount("ali"));
	}

	// An unknown user must be a 404, not a count of 0 that looks real.
	@Test
	void getFollowingCount_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.getFollowingCount("ghost"));
		verifyNoInteractions(followRepository);
	}

	// "Followers" counts the rows where the user is the one followed.
	@Test
	void getFollowersCount_countsRowsWhereUserIsFollowed() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(followRepository.countByFollowing(bob)).thenReturn(12L);

		// Act + Assert
		assertEquals(12L, followService.getFollowersCount("bob"));
	}

	// An unknown user must be a 404.
	@Test
	void getFollowersCount_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.getFollowersCount("ghost"));
		verifyNoInteractions(followRepository);
	}

	// The badge counts only PENDING incoming requests; answered ones are done.
	@Test
	void getFollowRequestsCount_countsPendingIncoming() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(followRequestRepository.countByTargetIdAndStatus(2L, FollowRequestStatus.PENDING)).thenReturn(3L);

		// Act + Assert
		assertEquals(3L, followService.getFollowRequestsCount("bob"));
	}

	// An unknown user must be a 404.
	@Test
	void getFollowRequestsCount_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.getFollowRequestsCount("ghost"));
		verifyNoInteractions(followRequestRepository);
	}

	// Outgoing counts only the caller's PENDING sent requests.
	@Test
	void getOutgoingRequestsCount_countsPendingOutgoing() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(followRequestRepository.countByRequesterIdAndStatus(1L, FollowRequestStatus.PENDING)).thenReturn(4L);

		// Act + Assert
		assertEquals(4L, followService.getOutgoingRequestsCount("ali"));
	}

	// An unknown user must be a 404.
	@Test
	void getOutgoingRequestsCount_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.getOutgoingRequestsCount("ghost"));
		verifyNoInteractions(followRequestRepository);
	}

	// =================================================================
	// =================== ACCEPT ALL (GOING PUBLIC) ===================
	// =================================================================

	// Going public accepts every waiting request, each with its own follow row
	// and notification. Stopping after the first would strand the rest.
	@Test
	void acceptAllPendingRequests_acceptsEveryPendingRequest() {
		// Arrange
		AppUser carl = user(3L, "carl", AccountStatus.PUBLIC);
		FollowRequest fromAli = pendingRequestFromAliToBob();
		FollowRequest fromCarl = new FollowRequest();
		fromCarl.setId(6L);
		fromCarl.setRequester(carl);
		fromCarl.setTarget(bob);
		fromCarl.setStatus(FollowRequestStatus.PENDING);
		List<FollowRequest> pending = List.of(fromAli, fromCarl);
		when(followRequestRepository.findAllByTargetIdAndStatus(2L, FollowRequestStatus.PENDING)).thenReturn(pending);

		// Act
		followService.acceptAllPendingRequests(bob);

		// Assert
		assertEquals(FollowRequestStatus.ACCEPTED, fromAli.getStatus());
		assertEquals(FollowRequestStatus.ACCEPTED, fromCarl.getStatus());
		verify(followRepository).insertIfAbsent(1L, 2L);
		verify(followRepository).insertIfAbsent(3L, 2L);
		verify(notificationService).createNotification(ali, bob, NotificationType.FOLLOW_REQUEST_ACCEPTED, null);
		verify(notificationService).createNotification(carl, bob, NotificationType.FOLLOW_REQUEST_ACCEPTED, null);
	}

	// No pending requests means nothing to do: no follows, no notifications.
	@Test
	void acceptAllPendingRequests_doesNothing_whenNoneArePending() {
		// Arrange
		List<FollowRequest> pending = List.of();
		when(followRequestRepository.findAllByTargetIdAndStatus(2L, FollowRequestStatus.PENDING)).thenReturn(pending);

		// Act
		followService.acceptAllPendingRequests(bob);

		// Assert
		verifyNoInteractions(followRepository, notificationService);
	}

	// =================================================================
	// =========================== IS FOLLOWED =========================
	// =================================================================

	// The answer comes from the (follower, following) row, in that order.
	@Test
	void isFollowed_returnsTrue_whenFollowRowExists() {
		// Arrange
		bothUsersExist();
		when(followRepository.existsByFollowerAndFollowing(ali, bob)).thenReturn(true);

		// Act + Assert
		assertTrue(followService.isFollowed("ali", "bob"));
	}

	// The false case, so a method hard-wired to true can't pass.
	@Test
	void isFollowed_returnsFalse_whenNoFollowRow() {
		// Arrange
		bothUsersExist();
		when(followRepository.existsByFollowerAndFollowing(ali, bob)).thenReturn(false);

		// Act + Assert
		assertFalse(followService.isFollowed("ali", "bob"));
	}

	// An unknown user must be a 404, not "not following".
	@Test
	void isFollowed_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.isFollowed("ali", "ghost"));
		verifyNoInteractions(followRepository);
	}

	// =================================================================
	// ============================ CAN VIEW ===========================
	// =================================================================
	// These are the privacy rules every post, comment, like and follower-list
	// read depends on.

	// A public account is visible to everyone, including anonymous callers,
	// without a database lookup.
	@Test
	void canView_returnsTrue_forPublicAccountEvenWhenAnonymous() {
		// Act + Assert
		assertTrue(followService.canView(null, bob));
		verifyNoInteractions(appUserRepository, followRepository);
	}

	// The owner always sees their own private account; they don't follow
	// themselves, so the follow check alone would lock them out.
	@Test
	void canView_returnsTrue_whenOwnerViewsOwnPrivateAccount() {
		// Arrange
		bob.setAccountStatus(AccountStatus.PRIVATE);

		// Act + Assert
		assertTrue(followService.canView("bob", bob));
		verifyNoInteractions(appUserRepository, followRepository);
	}

	// Anonymous callers never see a private account, and the null must not
	// reach findByUsername.
	@Test
	void canView_returnsFalse_whenAnonymousViewsPrivateAccount() {
		// Arrange
		bob.setAccountStatus(AccountStatus.PRIVATE);

		// Act + Assert
		assertFalse(followService.canView(null, bob));
		verifyNoInteractions(appUserRepository, followRepository);
	}

	// A token whose user was deleted counts as a stranger, not an error.
	@Test
	void canView_returnsFalse_whenViewerNoLongerExists() {
		// Arrange
		bob.setAccountStatus(AccountStatus.PRIVATE);
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertFalse(followService.canView("ghost", bob));
		verifyNoInteractions(followRepository);
	}

	// A follower sees the private account. The stub is (viewer, owner) in that
	// order: checking whether the owner follows the viewer would be wrong.
	@Test
	void canView_returnsTrue_whenViewerFollowsPrivateOwner() {
		// Arrange
		bob.setAccountStatus(AccountStatus.PRIVATE);
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(followRepository.existsByFollowerAndFollowing(ali, bob)).thenReturn(true);

		// Act + Assert
		assertTrue(followService.canView("ali", bob));
	}

	// A logged-in non-follower is shut out of a private account.
	@Test
	void canView_returnsFalse_whenViewerDoesNotFollowPrivateOwner() {
		// Arrange
		bob.setAccountStatus(AccountStatus.PRIVATE);
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(followRepository.existsByFollowerAndFollowing(ali, bob)).thenReturn(false);

		// Act + Assert
		assertFalse(followService.canView("ali", bob));
	}

	// The guard must stay silent when canView allows the read.
	@Test
	void requireCanView_passes_whenViewerCanView() {
		// Act + Assert
		assertDoesNotThrow(() -> followService.requireCanView(null, bob));
	}

	// The guard must throw 403 when canView refuses. This is what every other
	// service relies on to keep private posts closed.
	@Test
	void requireCanView_throwsForbidden_whenViewerCannotView() {
		// Arrange
		bob.setAccountStatus(AccountStatus.PRIVATE);

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> followService.requireCanView(null, bob));
	}

	// =================================================================
	// ======================= PENDING REQUEST ID ======================
	// =================================================================

	// The profile page needs the pending request's id to offer "Cancel request".
	@Test
	void getPendingRequestId_returnsId_whenRequestIsPending() {
		// Arrange
		bothUsersExist();
		Optional<FollowRequest> pending = Optional.of(pendingRequestFromAliToBob());
		when(followRequestRepository.findByRequesterIdAndTargetIdAndStatus(1L, 2L,
		      FollowRequestStatus.PENDING)).thenReturn(pending);

		// Act + Assert
		assertEquals(5L, followService.getPendingRequestId("ali", "bob"));
	}

	// Only PENDING counts. A lookup that ignored status could return an old
	// declined request's id; it would also leave this PENDING stub unused, which
	// strict stubs fails.
	@Test
	void getPendingRequestId_returnsNull_whenNothingIsPending() {
		// Arrange
		bothUsersExist();
		Optional<FollowRequest> pending = Optional.empty();
		when(followRequestRepository.findByRequesterIdAndTargetIdAndStatus(1L, 2L,
		      FollowRequestStatus.PENDING)).thenReturn(pending);

		// Act + Assert
		assertNull(followService.getPendingRequestId("ali", "bob"));
	}

	// An unknown user must be a 404, not "no request".
	@Test
	void getPendingRequestId_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> followService.getPendingRequestId("ghost", "bob"));
		verifyNoInteractions(followRequestRepository);
	}
}
