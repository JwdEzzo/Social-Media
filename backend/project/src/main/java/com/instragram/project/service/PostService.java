package com.instragram.project.service;

import com.instragram.project.dto.post.request.EditPostWithUploadRequest;
import com.instragram.project.dto.post.response.GetPostResponse;
import com.instragram.project.exception.BadRequestException;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostImage;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostImageRepository;
import com.instragram.project.repository.PostRepository;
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
	private final PostImageRepository postImageRepository;
	private final AppUserRepository appUserRepository;
	private final MappingMethods mappingMethods;
	private final FollowService followService;
	private final NotificationService notificationService;
	private final ImageUploadValidator imageUploadValidator;

	// Create Post with uploaded image
	@Transactional
	public void createPostWithUpload(String description, MultipartFile image, String username) {
		AppUser appUser = getUserOrThrow(username);

		if (image == null || image.isEmpty()) {
			throw new BadRequestException("An image file is required to create a post.");
		}
		try {
			// Image first: a rejected file must not leave an image-less post behind
			PostImage postImage = new PostImage();
			applyImage(postImage, image);

			Post post = new Post();
			post.setDescription(description);
			post.setAppUser(appUser);
			postRepository.save(post);

			postImage.setPost(post);
			postImageRepository.save(postImage);

		} catch (IOException ex) {
			throw new RuntimeException("Failed to save uploaded image", ex);
		}
	}

	/**
	 * Get a page of the posts of a private account that is followed by the current
	 * user. The {@code Pageable} carries the page number, size and sort, and the
	 * returned {@link Page} carries the total count so the caller can render
	 * pagination controls.
	 */
	public Page<GetPostResponse> getPostsByPrivateAccountTheUserFollows(String followerUsername,
	      String privateAccountUsername, Pageable pageable) {
		return postRepository.findPrivateAccountPostsIfFollowing(followerUsername, privateAccountUsername, pageable)
		                     .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	/**
	 * Get a post by id, only if the viewer may see its owner's posts (see
	 * {@link FollowService#canView}). A null viewer only sees posts from public
	 * accounts.
	 */
	public GetPostResponse getPostById(Long id, String viewerUsername) {
		Post post = getPostOrThrow(id);
		if (!followService.canView(viewerUsername, post.getAppUser())) {
			throw new ForbiddenException("This account is private.");
		}
		return mappingMethods.convertPostEntityToGetPostResponse(post);
	}

	/**
	 * Get a page of a user's posts.
	 * <p>
	 * Maps each post directly rather than going through the by-username list
	 * mapper: the query already restricts to {@code username}, so that mapper's
	 * extra filter is a no-op here — and filtering after the page is fetched would
	 * make the page contents disagree with the count.
	 */
	public Page<GetPostResponse> getPostsByUsername(String ownerUsername, String viewerUsername, Pageable pageable) {
		return postRepository.findVisibleByOwnerUsername(ownerUsername, viewerUsername, pageable)
		                     .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	// Get a page of all posts
	public Page<GetPostResponse> getAllPosts(String viewerUsername, Pageable pageable) {
		return postRepository.findAllVisibleTo(viewerUsername, pageable)
		                     .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	// Get a page of all posts excluding the given user's own
	public Page<GetPostResponse> getAllPostsExcludingUser(String username, Pageable pageable) {
		return postRepository.findAllPostsExceptByCurrentUser(username, pageable)
		                     .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	// Get a page of the posts liked by a specified user
	public Page<GetPostResponse> getPostslikedByUser(String username, Pageable pageable) {
		getUserOrThrow(username);
		return postRepository.findPostsLikedByUser(username, pageable)
		                     .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	// Get a page of the posts saved by a specified user
	public Page<GetPostResponse> getPostsSavedByUser(String username, Pageable pageable) {
		getUserOrThrow(username);
		return postRepository.findPostsSavedByUser(username, pageable)
		                     .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	// Get a page of the posts by the users that a user follows
	public Page<GetPostResponse> getPostsByFollowings(Long id, Pageable pageable) {
		getUserOrThrow(id);
		return postRepository.findPostsByFollowing(id, pageable)
		                     .map(mappingMethods::convertPostEntityToGetPostResponse);
	}

	// Get posts count
	public long getPostCount(String username) {

		getUserOrThrow(username);

		return postRepository.countByAppUserUsername(username);
	}

	// Update/Edit a post; a new image is optional and replaces the stored one when
	// provided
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
			PostImage postImage = postImageRepository.findByPostId(postId).orElseGet(PostImage::new);
			postImage.setPost(oldPost);
			applyImage(postImage, image);
			postImageRepository.save(postImage);
		}

		oldPost.setUpdatedAt(now);
		postRepository.save(oldPost);

	}

	// Delete Post by id
	public void deletePost(Long postId) {

		Post post = getPostOrThrow(postId);

		postRepository.delete(post);
	}

	// Delete Post By User
	@Transactional
	public void deletePostByUser(String username, Long postId) {
		Post post = getPostOrThrow(postId);

		// User2 : John logs in
		// John tries to delete User1 Bob post
		// post.getAppUser().getUsername() = User1.getUsername() : Bob
		// bob!=John => Exception
		// User2 cant delete User1 posts
		if (!post.getAppUser().getUsername().equals(username)) {
			throw new ForbiddenException("You do not have permission to delete this post.");
		}
		// 1. Authentication: Get logged-in user (user2)
		// 2. Authorization: Check if post owner == logged-in user
		// 3. If different → FORBIDDEN (403) response
		// 4. If same → Delete the post
		// Notifications first: the cleanup looks up the post's comments and replies
		notificationService.deleteAllForPost(postId);
		postRepository.delete(post);
	}

	// Delete all posts
	public void deleteAllPosts() {
		postRepository.deleteAll();
	}

	// Get a post's image (bytes and content type) in one query
	public PostImage getPostImage(Long postId) {
		return postImageRepository.findByPostId(postId)
		                          .orElseThrow(
		                                () -> new NotFoundException("No image is stored for post " + postId + "."));
	}

	// Stores the type detected from the bytes, never the client's Content-Type
	private void applyImage(PostImage postImage, MultipartFile image) throws IOException {
		byte[] data = image.getBytes();
		String type = imageUploadValidator.requireAllowedType(data,
		      "The uploaded file must be a JPEG, PNG, GIF or WebP image.");
		postImage.setImageData(data);
		postImage.setImageName(image.getOriginalFilename());
		postImage.setImageType(type);
		postImage.setImageSize(image.getSize());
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
