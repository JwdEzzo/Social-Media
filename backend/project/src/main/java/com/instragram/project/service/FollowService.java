package com.instragram.project.service;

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
import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class FollowService {

	private final FollowRepository followRepository;
	private final AppUserRepository appUserRepository;
	private final FollowRequestRepository followRequestRepository;
	private final MappingMethods mappingMethods;
	private final NotificationService notificationService;

	@Transactional
	public void toggleFollow(String followerUsername, String followingUsername) {
		AppUser follower = getUserOrThrow(followerUsername);
		AppUser following = getUserOrThrow(followingUsername);

		if (followerUsername.equals(followingUsername)) {
			throw new BadRequestException("You cannot follow yourself.");
		}

		// Step 1: Unfollow first: a deleted row means they were following. No
		// exists-check before it, since two concurrent requests could both pass it.
		if (followRepository.deleteByFollowerAndFollowing(follower, following) > 0) {
			log.info("{} unfollowed {}", followerUsername, followingUsername);

			notificationService.deleteFollowNotification(following.getId(),
			      follower.getId(),
			      NotificationType.FOLLOW);

			return;
		}

		// Step 2: Public account, so follow directly. 0 rows inserted means a
		// concurrent request followed first, and only the request that inserted
		// notifies.
		if (following.getAccountStatus() == AccountStatus.PUBLIC) {
			if (followRepository.insertIfAbsent(follower.getId(), following.getId()) == 0) {
				return;
			}
			log.info("{} followed {}", followerUsername, followingUsername);

			notificationService.createNotification(following,
			      follower,
			      NotificationType.FOLLOW, null);

		} else {
			// Step 3: Private account, so send a request. The partial unique index allows
			// one PENDING request per pair, so 0 rows inserted means one is already
			// pending.
			if (followRequestRepository.insertPendingIfAbsent(follower.getId(), following.getId()) == 0) {
				throw new AlreadyExistsException(
				      "You have already sent a follow request to '" + followingUsername + "'.");
			}
			log.info("{} sent a follow request to {}", followerUsername, followingUsername);

			notificationService.createNotification(following,
			      follower,
			      NotificationType.FOLLOW_REQUEST_SENT, null);
		}
	}

	@Transactional
	public void respondToFollowRequest(Long requestId, String targetUsername, boolean accepted) {
		FollowRequest followRequest = getFollowRequestOrThrow(requestId);

		if (!followRequest.getTarget().getUsername().equals(targetUsername)) {
			throw new ForbiddenException("You cannot respond to this follow request.");
		}

		if (followRequest.getStatus() != FollowRequestStatus.PENDING) {
			throw new BadRequestException("This request has already been responded to.");
		}

		if (accepted) {
			acceptRequest(followRequest);
			return;
		}

		followRequest.setStatus(FollowRequestStatus.DECLINED);
		followRequestRepository.save(followRequest);
		deleteRequestSentNotification(followRequest);
		log.info("{} declined follow request from {}", targetUsername, followRequest.getRequester().getUsername());
		// No notification on decline, don't tell someone they were rejected
	}

	@Transactional
	public void cancelFollowRequest(Long requestId, String requesterUsername) {

		FollowRequest followRequest = getFollowRequestOrThrow(requestId);

		if (!followRequest.getRequester().getUsername().equals(requesterUsername)) {
			throw new ForbiddenException("You cannot cancel this follow request.");
		}

		// Only a PENDING request can be cancelled. An accepted one already made them a
		// follower, and deleting a declined one would also delete the "requested to
		// follow you" notification of a newer pending request between the same users.
		if (followRequestRepository.deleteByIdAndStatus(requestId, FollowRequestStatus.PENDING) == 0) {
			throw new BadRequestException("This request has already been responded to.");
		}
		deleteRequestSentNotification(followRequest);
		log.info("{} cancelled follow request to {}", requesterUsername, followRequest.getTarget().getUsername());
	}

	public Page<FollowRequestResponse> getAllPendingIncomingRequests(String targetUsername, Pageable pageable) {

		AppUser targetUser = getUserOrThrow(targetUsername);

		return followRequestRepository
		      .findAllByTargetIdAndStatus(targetUser.getId(), FollowRequestStatus.PENDING, pageable)
		      .map(mappingMethods::convertFollowRequestToResponse);

	}

	public long getFollowingCount(String username) {
		AppUser user = getUserOrThrow(username);
		long count = followRepository.countByFollower(user);
		return count;
	}

	/**
	 * Auto-accept all pending requests when a user switches PRIVATE -> PUBLIC
	 */
	@Transactional
	public void acceptAllPendingRequests(AppUser target) {
		List<FollowRequest> pendingRequests = followRequestRepository.findAllByTargetIdAndStatus(target.getId(),
		      FollowRequestStatus.PENDING);

		for (FollowRequest request : pendingRequests) {
			acceptRequest(request);
		}
	}

	public long getFollowersCount(String username) {
		AppUser user = getUserOrThrow(username);
		long count = followRepository.countByFollowing(user);
		return count;
	}

	public boolean isFollowed(String followerUsername, String followingUsername) {
		AppUser follower = getUserOrThrow(followerUsername);
		AppUser following = getUserOrThrow(followingUsername);

		boolean isFollowed = followRepository.existsByFollowerAndFollowing(follower, following);
		return isFollowed;
	}

	/**
	 * Whether the viewer may see {@code owner}'s posts and follow lists: the account
	 * is public, the viewer is the owner, or follows them. A null viewer only sees
	 * public accounts. PostRepository repeats this rule in JPQL; keep them in sync.
	 */
	public boolean canView(String viewerUsername, AppUser owner) {
		if (owner.getAccountStatus() == AccountStatus.PUBLIC || owner.getUsername().equals(viewerUsername)) {
			return true;
		}

		if (viewerUsername == null) {
			return false;
		}

		Optional<AppUser> viewer = appUserRepository.findByUsername(viewerUsername);
		if (viewer.isEmpty()) {
			return false;
		}

		boolean doesViewerFollowOwner = followRepository.existsByFollowerAndFollowing(viewer.get(), owner);
		return doesViewerFollowOwner;
	}

	/**
	 * Throws {@link ForbiddenException} unless {@link #canView} allows it. Use it
	 * before reading or adding to anything on a post (comments, replies, likes,
	 * saves, counts), so a private account's posts stay closed to non-followers.
	 */
	public void requireCanView(String viewerUsername, AppUser owner) {
		if (!canView(viewerUsername, owner)) {
			throw new ForbiddenException("This account is private.");
		}
	}

	/**
	 * Only a PENDING request, never an older declined one between the same users.
	 */
	public Long getPendingRequestId(String requesterUsername, String targetUsername) {
		AppUser requester = getUserOrThrow(requesterUsername);
		AppUser target = getUserOrThrow(targetUsername);

		return followRequestRepository
		      .findByRequesterIdAndTargetIdAndStatus(requester.getId(), target.getId(), FollowRequestStatus.PENDING)
		      .map(FollowRequest::getId)
		      .orElse(null);
	}

	public long getFollowRequestsCount(String targetUsername) {
		AppUser user = getUserOrThrow(targetUsername);
		long count = followRequestRepository.countByTargetIdAndStatus(user.getId(), FollowRequestStatus.PENDING);
		return count;
	}

	public Page<FollowRequestResponse> getAllOutgoingRequests(String requesterUsername, Pageable pageable) {

		AppUser user = getUserOrThrow(requesterUsername);
		return followRequestRepository
		      .findAllByRequesterIdAndStatus(user.getId(), FollowRequestStatus.PENDING, pageable)
		      .map(mappingMethods::convertFollowRequestToResponse);
	}

	public long getOutgoingRequestsCount(String requesterUsername) {
		AppUser user = getUserOrThrow(requesterUsername);
		long count = followRequestRepository.countByRequesterIdAndStatus(user.getId(), FollowRequestStatus.PENDING);
		return count;
	}

	private AppUser getUserOrThrow(String username) {
		return appUserRepository.findByUsername(username)
		      .orElseThrow(() -> new NotFoundException("User '" + username + "' was not found."));
	}

	private FollowRequest getFollowRequestOrThrow(Long id) {
		return followRequestRepository.findById(id)
		      .orElseThrow(() -> new NotFoundException("Follow request " + id + " was not found."));
	}

	/**
	 * Creates the follow and notifies the requester. Callers have already checked
	 * that the request is PENDING and belongs to its target.
	 */
	private void acceptRequest(FollowRequest followRequest) {
		followRequest.setStatus(FollowRequestStatus.ACCEPTED);
		// insertIfAbsent, not save: if they already follow, the unique constraint
		// would fail the whole accept
		followRepository.insertIfAbsent(followRequest.getRequester().getId(), followRequest.getTarget().getId());
		followRequestRepository.save(followRequest);
		deleteRequestSentNotification(followRequest);
		log.info("{} accepted follow request from {}", followRequest.getTarget().getUsername(),
		      followRequest.getRequester().getUsername());

		notificationService.createNotification(followRequest.getRequester(),
		      followRequest.getTarget(),
		      NotificationType.FOLLOW_REQUEST_ACCEPTED, null);
	}

	/**
	 * Remove "X requested to follow you" from the target's inbox once the request
	 * is no longer pending: accepted, declined or cancelled.
	 */
	private void deleteRequestSentNotification(FollowRequest followRequest) {
		notificationService.deleteFollowNotification(followRequest.getTarget().getId(),
		      followRequest.getRequester().getId(),
		      NotificationType.FOLLOW_REQUEST_SENT);
	}
}
