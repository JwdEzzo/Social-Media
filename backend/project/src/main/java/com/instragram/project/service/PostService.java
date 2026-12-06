package com.instragram.project.service;

import com.instragram.project.dto.post.request.EditPostWithUploadRequest;
import com.instragram.project.dto.post.response.GetPostResponse;
import com.instragram.project.exception.BadRequestException;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.storage.ImageCleanup;
import com.instragram.project.storage.ImageKeys;
import com.instragram.project.storage.ImageStorage;
import java.io.IOException;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@Slf4j
@RequiredArgsConstructor
public class PostService {

	private final PostRepository postRepository;
	private final AppUserRepository appUserRepository;
	private final MappingMethods mappingMethods;
	private final FollowService followService;
	private final NotificationService notificationService;
	private final ImageUploadValidator imageUploadValidator;
	private final ImageStorage imageStorage;
	private final ImageCleanup imageCleanup;

	@Transactional
	public void createPostWithUpload(String description, MultipartFile image, String username) {
		AppUser appUser = getUserOrThrow(username);

		if (image == null || image.isEmpty()) {
			throw new BadRequestException("An image file is required to create a post.");
		}
		try {
			// Image first: a rejected file must not leave an image-less post behind
			String key = storeImage(image);

			Post post = new Post();
			post.setDescription(description);
			post.setAppUser(appUser);
			post.setImageKey(key);
			postRepository.save(post);

		} catch (IOException ex) {
			throw new RuntimeException("Failed to save uploaded image", ex);
		}
	}

	public Page<GetPostResponse> getPostsByPrivateAccountTheUserFollows(String followerUsername,
	      String privateAccountUsername, Pageable pageable) {
		return postRepository.findPrivateAccountPostsIfFollowing(followerUsername, privateAccountUsername, pageable)
		      .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	/**
	 * Only if the viewer may see the owner's posts (see {@link FollowService#canView}).
	 * A null viewer only sees posts from public accounts.
	 */
	public GetPostResponse getPostById(Long id, String viewerUsername) {
		Post post = getPostOrThrow(id);
		if (!followService.canView(viewerUsername, post.getAppUser())) {
			throw new ForbiddenException("This account is private.");
		}
		return mappingMethods.convertPostEntityToGetPostResponse(post);
	}

	public Page<GetPostResponse> getPostsByUsername(String ownerUsername, String viewerUsername, Pageable pageable) {
		return postRepository.findVisibleByOwnerUsername(ownerUsername, viewerUsername, pageable)
		      .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	public Page<GetPostResponse> getAllPosts(String viewerUsername, Pageable pageable) {
		return postRepository.findAllVisibleTo(viewerUsername, pageable)
		      .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	public Page<GetPostResponse> getAllPostsExcludingUser(String username, Pageable pageable) {
		return postRepository.findAllPostsExceptByCurrentUser(username, pageable)
		      .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	public Page<GetPostResponse> getPostslikedByUser(String username, Pageable pageable) {
		getUserOrThrow(username);
		return postRepository.findPostsLikedByUser(username, pageable)
		      .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	public Page<GetPostResponse> getPostsSavedByUser(String username, Pageable pageable) {
		getUserOrThrow(username);
		return postRepository.findPostsSavedByUser(username, pageable)
		      .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	public Page<GetPostResponse> getPostsByFollowings(Long id, Pageable pageable) {
		getUserOrThrow(id);
		return postRepository.findPostsByFollowing(id, pageable)
		      .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	public long getPostCount(String username) {

		getUserOrThrow(username);

		return postRepository.countByAppUserUsername(username);
	}

	@Transactional
	public void updatePostWithUpload(Long postId, EditPostWithUploadRequest requestDto, String username)
	      throws IOException {
		AppUser appUser = getUserOrThrow(username);
		Post oldPost = getPostOrThrow(postId);
		LocalDateTime now = LocalDateTime.now();

		if (oldPost.getAppUser() != appUser || !oldPost.getAppUser().getUsername().equals(username)) {
			throw new ForbiddenException("You do not have permission to edit this post.");
		}

		oldPost.setDescription(requestDto.getDescription());

		MultipartFile image = requestDto.getImage();
		if (image != null && !image.isEmpty()) {
			String oldKey = oldPost.getImageKey();
			oldPost.setImageKey(storeImage(image));
			imageCleanup.deleteAfterCommit(oldKey);
		}

		oldPost.setUpdatedAt(now);
		postRepository.save(oldPost);

	}

	@Transactional
	public void deletePostByUser(String username, Long postId) {
		Post post = getPostOrThrow(postId);

		if (!post.getAppUser().getUsername().equals(username)) {
			throw new ForbiddenException("You do not have permission to delete this post.");
		}
		// Notifications first: the cleanup looks up the post's comments and replies
		String imageKey = post.getImageKey();
		notificationService.deleteAllForPost(postId);
		postRepository.delete(post);
		imageCleanup.deleteAfterCommit(imageKey);
	}

	/**
	 * Validates and uploads under a new key, and removes the object again if the
	 * transaction rolls back. The type (and so the extension) is the one detected
	 * from the bytes, never the client's Content-Type or filename.
	 */
	private String storeImage(MultipartFile image) throws IOException {
		byte[] data = image.getBytes();
		String type = imageUploadValidator.requireAllowedType(data,
		      "The uploaded file must be a JPEG, PNG, GIF or WebP image.");
		String key = ImageKeys.newKey("posts", type);
		imageStorage.put(key, data, type);
		imageCleanup.deleteOnRollback(key);
		return key;
	}

	private AppUser getUserOrThrow(String username) {
		return appUserRepository.findByUsername(username)
		      .orElseThrow(() -> new NotFoundException("User '" + username + "' was not found."));
	}

	private AppUser getUserOrThrow(Long id) {
		return appUserRepository.findById(id)
		      .orElseThrow(() -> new NotFoundException("User with id " + id + " was not found."));
	}

	private Post getPostOrThrow(Long id) {
		return postRepository.findById(id)
		      .orElseThrow(() -> new NotFoundException("Post with id " + id + " was not found."));
	}

}
