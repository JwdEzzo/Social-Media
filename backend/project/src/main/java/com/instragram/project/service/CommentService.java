package com.instragram.project.service;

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
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class CommentService {

	private final CommentRepository commentRepository;
	private final AppUserRepository appUserRepository;
	private final MappingMethods mappingMethods;
	private final NotificationService notificationService;
	private final FollowService followService;
	private final PostRepository postRepository;

	// Create Comment
	@Transactional
	public void createComment(WriteCommentRequest requestDto, String username) {
		AppUser appUser = getUserOrThrow(username);

		Comment comment = mappingMethods.convertWriteCommentRequestToCommentEntity(appUser, requestDto);
		followService.requireCanView(username, comment.getPost().getAppUser());
		commentRepository.save(comment);

		notificationService.createNotification(comment.getPost().getAppUser(), // recipient - the post owner
				appUser, // sender - the person commenting
				NotificationType.COMMENT, requestDto.getPostId() // entityId
		);
	}

	/**
	 * Get a page of the comments on a post. The {@code Pageable} carries the page
	 * number, size and sort, and the returned {@link Page} carries the total count
	 * so the caller can render pagination controls.
	 */
	public Page<Comment> findByPostId(Long postId, String viewerUsername, Pageable pageable) {
		followService.requireCanView(viewerUsername, getPostOrThrow(postId).getAppUser());
		return commentRepository.findByPostId(postId, pageable);
	}

	// Update a comment
	@Transactional
	public void editComment(Long commentId, EditCommentRequest requestDto, String username) {
		Comment comment = getCommentOrThrow(commentId);
		if (!comment.getAppUser().getUsername().equals(username)) {
			throw new ForbiddenException("You do not have permission to edit this comment.");
		}
		comment.setContent(requestDto.getContent());
		commentRepository.save(comment);
	}

	// Delete comment by Post/Comment Owner
	@Transactional
	public void deleteCommentByPostOrCommentOwner(Long commentId, String username) {
		AppUser appUser = getUserOrThrow(username);

		Comment comment = getCommentOrThrow(commentId);
		boolean isCommentOwner = comment.getAppUser().getId().equals(appUser.getId());
		boolean isPostOwner = comment.getPost().getAppUser().getId().equals(appUser.getId());

		if (!isCommentOwner && !isPostOwner) {
			throw new ForbiddenException("You do not have permission to delete this comment.");
		}

		// Sender is always the commenter — regardless of who is performing the deletion
		notificationService.deleteEntityNotification(comment.getPost().getAppUser().getId(), // recipient — post owner
				comment.getAppUser().getId(), // sender — commenter
				NotificationType.COMMENT, comment.getPost().getId() // entityId
		);
		// Likes on it, replies to it and likes on those replies
		notificationService.deleteAllForComment(commentId);

		commentRepository.deleteById(commentId);
	}

	// Get number of comments on a post
	public long getCommentCount(Long postId, String viewerUsername) {
		followService.requireCanView(viewerUsername, getPostOrThrow(postId).getAppUser());
		return commentRepository.countByPostId(postId);
	}

	private AppUser getUserOrThrow(String username) {
		return appUserRepository.findByUsername(username)
				.orElseThrow(() -> new NotFoundException("User '" + username + "' was not found."));
	}

	private Post getPostOrThrow(Long id) {
		return postRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("Post with id " + id + " was not found."));
	}

	private Comment getCommentOrThrow(Long id) {
		return commentRepository.findById(id)
				.orElseThrow(() -> new NotFoundException("Comment with id " + id + " was not found."));
	}

}
