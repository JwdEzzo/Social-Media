package com.instragram.project.service;

import com.instragram.project.enums.NotificationType;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentLike;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.CommentLikeRepository;
import com.instragram.project.repository.CommentRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CommentLikeService {

	private final AppUserRepository appUserRepository;
	private final CommentRepository commentRepository;
	private final CommentLikeRepository commentLikeRepository;
	private final NotificationService notificationService;
	private final FollowService followService;

	@Transactional
	public void toggleLike(String username, Long commentId) {
		AppUser user = getUserOrThrow(username);

		Comment comment = getCommentOrThrow(commentId);

		// Step 1: Unlike first: a deleted row means it was liked. No exists-check
		// before it, since two concurrent requests could both pass it.
		if (commentLikeRepository.deleteByAppUserAndComment(user, comment) > 0) {
			notificationService.deleteEntityNotification(comment.getAppUser().getId(),
			      user.getId(),
			      NotificationType.COMMENT_LIKE, commentId);
			return;
		}

		// Step 2: Not liked, so like it. 0 rows inserted means a concurrent request
		// liked it first, and only the request that inserted notifies. Unliking stays
		// allowed after losing access; liking needs it.
		followService.requireCanView(username, comment.getPost().getAppUser());
		if (commentLikeRepository.insertIfAbsent(user.getId(), commentId) > 0) {
			notificationService.createNotification(comment.getAppUser(),
			      user,
			      NotificationType.COMMENT_LIKE, commentId);
		}
	}

	public Long getLikeCount(Long commentId, String viewerUsername) {
		Comment comment = getCommentOrThrow(commentId);
		followService.requireCanView(viewerUsername, comment.getPost().getAppUser());
		return commentLikeRepository.countByComment(comment);
	}

	public Page<CommentLike> getLikesByUser(String username, Pageable pageable) {
		AppUser user = getUserOrThrow(username);

		return commentLikeRepository.findByAppUser(user, pageable);
	}

	public boolean isLikedByUser(String username, Long commentId) {
		AppUser appUser = getUserOrThrow(username);
		Comment comment = getCommentOrThrow(commentId);

		return commentLikeRepository.existsByAppUserAndComment(appUser, comment);
	}

	private AppUser getUserOrThrow(String username) {
		return appUserRepository.findByUsername(username)
		      .orElseThrow(() -> new NotFoundException("User '" + username + "' was not found."));
	}

	private Comment getCommentOrThrow(Long id) {
		return commentRepository.findById(id)
		      .orElseThrow(() -> new NotFoundException("Comment with id " + id + " was not found."));
	}

}
