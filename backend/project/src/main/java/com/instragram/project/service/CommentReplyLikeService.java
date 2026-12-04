package com.instragram.project.service;

import com.instragram.project.enums.NotificationType;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.CommentReplyLike;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.CommentReplyLikeRepository;
import com.instragram.project.repository.CommentReplyRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CommentReplyLikeService {

	private final AppUserRepository appUserRepository;
	private final CommentReplyRepository commentReplyRepository;
	private final CommentReplyLikeRepository commentReplyLikeRepository;
	private final NotificationService notificationService;
	private final FollowService followService;

	@Transactional
	public void toggleLike(String username, Long commentReplyId) {
		AppUser user = getUserOrThrow(username);

		CommentReply commentReply = getCommentReplyOrThrow(commentReplyId);

		// Step 1: Unlike first: a deleted row means it was liked. No exists-check
		// before it, since two concurrent requests could both pass it.
		if (commentReplyLikeRepository.deleteByAppUserAndCommentReply(user, commentReply) > 0) {
			notificationService.deleteEntityNotification(commentReply.getAppUser().getId(),
			      user.getId(),
			      NotificationType.REPLY_LIKE, commentReplyId);
			return;
		}

		// Step 2: Not liked, so like it. 0 rows inserted means a concurrent request
		// liked it first, and only the request that inserted notifies. Unliking stays
		// allowed after losing access; liking needs it.
		followService.requireCanView(username, commentReply.getComment().getPost().getAppUser());
		if (commentReplyLikeRepository.insertIfAbsent(user.getId(), commentReplyId) > 0) {
			// Same recipient as the unlike path above, so unliking removes this row
			notificationService.createNotification(commentReply.getAppUser(),
			      user,
			      NotificationType.REPLY_LIKE, commentReplyId);
		}
	}

	public Long getLikeCount(Long commentReplyId, String viewerUsername) {
		CommentReply commentReply = getCommentReplyOrThrow(commentReplyId);
		followService.requireCanView(viewerUsername, commentReply.getComment().getPost().getAppUser());
		return commentReplyLikeRepository.countByCommentReply(commentReply);
	}

	public Page<CommentReplyLike> getLikesByUser(String username, Pageable pageable) {
		AppUser user = getUserOrThrow(username);

		return commentReplyLikeRepository.findByAppUser(user, pageable);
	}

	public boolean isLikedByUser(String username, Long commentReplyId) {
		AppUser appUser = getUserOrThrow(username);
		CommentReply commentReply = getCommentReplyOrThrow(commentReplyId);

		return commentReplyLikeRepository.existsByAppUserAndCommentReply(appUser, commentReply);
	}

	private AppUser getUserOrThrow(String username) {
		return appUserRepository.findByUsername(username)
		      .orElseThrow(() -> new NotFoundException("User '" + username + "' was not found."));
	}

	private CommentReply getCommentReplyOrThrow(Long id) {
		return commentReplyRepository.findById(id)
		      .orElseThrow(() -> new NotFoundException("Reply with id " + id + " was not found."));
	}

}