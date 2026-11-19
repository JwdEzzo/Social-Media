package com.instragram.project.controller;

import com.instragram.project.dto.reply.request.EditReplyRequest;
import com.instragram.project.dto.reply.request.WriteReplyRequest;
import com.instragram.project.dto.reply.response.GetReplyResponse;
import com.instragram.project.service.CommentReplyService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@CrossOrigin("*")
@RequestMapping("/api/instagram/comment-replies")
@Slf4j
public class CommentReplyController {

	private final CommentReplyService commentReplyService;

	public CommentReplyController(CommentReplyService commentReplyService) {
		this.commentReplyService = commentReplyService;
	}

	// Create Comment Reply
	@PostMapping("/create-reply")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<Void> createCommentReply(@Valid @RequestBody WriteReplyRequest requestDto,
			Authentication authentication) {
		String username = authentication.getName();
		commentReplyService.createCommentReply(requestDto, username);
		return ResponseEntity.status(HttpStatus.CREATED).build();
	}

	// GET: Reply Count on a Comment
	@GetMapping("/comment/{commentId}/reply-count")
	public ResponseEntity<Long> getReplyCount(@PathVariable Long commentId, Authentication authentication) {
		try {
			Long count = commentReplyService.getReplyCount(commentId, authentication == null ? null : authentication.getName());
			return ResponseEntity.ok(count);
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
		}
	}

	// Get Replies By CommentId, paginated — ?page=0&size=20&sort=createdAt,desc
	@GetMapping("/comment/{commentId}")
	public ResponseEntity<PagedModel<GetReplyResponse>> getRepliesByCommentId(@PathVariable Long commentId,
			@PageableDefault(size = 10, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
			Authentication authentication) {
		try {
			Page<GetReplyResponse> commentReplies = commentReplyService.findByCommentId(commentId, authentication == null ? null : authentication.getName(), pageable);
			return ResponseEntity.status(HttpStatus.OK).body(new PagedModel<>(commentReplies));
		} catch (Exception e) {
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
		}
	}

	// Update Comment
	@PutMapping("/edit-reply/{commentReplyId}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<Void> editCommentReply(@PathVariable Long commentReplyId,
			@Valid @RequestBody EditReplyRequest request,
			Authentication authentication) {
		String username = authentication.getName();
		commentReplyService.editCommentReply(commentReplyId, request, username);
		return ResponseEntity.status(HttpStatus.OK).build();
	}

	@DeleteMapping("/delete-reply/{commentReplyId}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<Void> deleteCommentReply(@PathVariable Long commentReplyId, Authentication authentication) {
		log.info("Started deleting process for comment reply ID: {}", commentReplyId);
		commentReplyService.deleteCommentReplyByPostOrCommentOrReplyOwner(commentReplyId, authentication.getName());
		return ResponseEntity.noContent().build();
	}

}
