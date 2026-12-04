package com.instragram.project.service;

import com.instragram.project.exception.NotFoundException;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostSave;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.repository.PostSaveRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
public class PostSaveService {

	private final PostSaveRepository postSaveRepository;
	private final AppUserRepository appUserRepository;
	private final PostRepository postRepository;
	private final FollowService followService;

	@Transactional
	public void toggleSave(String username, Long postId) {
		AppUser user = getUserOrThrow(username);
		Post post = getPostOrThrow(postId);

		// Unsave, or save if nothing was deleted. Both statements are safe under
		// concurrent requests: the insert skips a row that already exists.
		if (postSaveRepository.deleteByAppUserAndPost(user, post) == 0) {
			// Unsaving stays allowed after losing access; saving needs it
			followService.requireCanView(username, post.getAppUser());
			postSaveRepository.insertIfAbsent(user.getId(), postId);
		}
	}

	public Long getSaveCount(Long postId, String viewerUsername) {
		Post post = getPostOrThrow(postId);
		followService.requireCanView(viewerUsername, post.getAppUser());
		return postSaveRepository.countByPost(post);
	}

	public Page<PostSave> getSavesByUser(String username, Pageable pageable) {
		AppUser user = getUserOrThrow(username);
		return postSaveRepository.findByAppUser(user, pageable);
	}

	public boolean isSavedByUser(String username, Long postId) {
		AppUser user = getUserOrThrow(username);
		Post post = getPostOrThrow(postId);

		return postSaveRepository.existsByAppUserAndPost(user, post);
	}

	private AppUser getUserOrThrow(String username) {
		return appUserRepository.findByUsername(username)
		      .orElseThrow(() -> new NotFoundException("User '" + username + "' was not found."));
	}

	private Post getPostOrThrow(Long id) {
		return postRepository.findById(id)
		      .orElseThrow(() -> new NotFoundException("Post with id " + id + " was not found."));
	}
}