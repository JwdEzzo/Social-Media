package com.instragram.project.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.post.request.EditPostWithUploadRequest;
import com.instragram.project.dto.post.response.GetPostResponse;
import com.instragram.project.exception.BadRequestException;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.exception.StorageException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.storage.ImageCleanup;
import com.instragram.project.storage.ImageStorage;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.web.MockMultipartFile;

/**
 * Every collaborator is a mock; privacy is tested in {@code FollowServiceTest}.
 * The list methods are pass-throughs: an exact-argument stub left unused by a
 * wrong query fails strict stubs.
 */
@ExtendWith(MockitoExtension.class)
class PostServiceTest {

	@Mock
	PostRepository postRepository;
	@Mock
	ImageStorage imageStorage;
	@Mock
	ImageCleanup imageCleanup;
	@Mock
	AppUserRepository appUserRepository;
	@Mock
	MappingMethods mappingMethods;
	@Mock
	FollowService followService;
	@Mock
	NotificationService notificationService;
	@Mock
	ImageUploadValidator imageUploadValidator;

	@InjectMocks
	PostService postService;

	private final Pageable pageable = PageRequest.of(0, 10);

	private AppUser ali;
	private AppUser bob;
	private Post alisPost;

	@BeforeEach
	void setUp() {
		ali = user(1L, "ali");
		bob = user(2L, "bob");
		alisPost = new Post();
		alisPost.setId(10L);
		alisPost.setDescription("old caption");
		alisPost.setAppUser(ali);
		alisPost.setImageKey("posts/old.png");
	}

	private static AppUser user(Long id, String username) {
		AppUser user = new AppUser();
		user.setId(id);
		user.setUsername(username);
		return user;
	}

	// One post mapped to one response: enough to show the page went through the
	// converter without building the expected page the way the code does.
	private GetPostResponse mapsAlisPost() {
		GetPostResponse response = new GetPostResponse();
		when(mappingMethods.convertPostEntityToGetPostResponse(alisPost)).thenReturn(response);
		return response;
	}

	private Page<Post> pageOfAlisPost() {
		return new PageImpl<>(List.of(alisPost));
	}

	// =================================================================
	// ========================== CREATE POST ==========================
	// =================================================================

	/*
	 * The client claims "text/plain" while the validator detects "image/jpeg";
	 * the stored type and the key's extension must come from the detected one.
	 * InOrder pins the sequence: check, store, register the rollback cleanup,
	 * and only then the row, so a row never points at an object that isn't there.
	 */
	@Test
	void createPostWithUpload_storesImageUnderNewKey_withDetectedType() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		byte[] bytes = {1, 2, 3};
		MockMultipartFile image = new MockMultipartFile("image", "beach.png", "text/plain", bytes);
		// anyString(): the message wording is not what this test is about
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/jpeg");

		// Act
		postService.createPostWithUpload("at the beach", image, "ali");

		// Assert
		ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
		verify(imageStorage).put(key.capture(), eq(bytes), eq("image/jpeg"));
		assertThat(key.getValue()).matches("posts/[0-9a-f-]{36}\\.jpg");

		ArgumentCaptor<Post> post = ArgumentCaptor.forClass(Post.class);
		verify(postRepository).save(post.capture());
		assertEquals(key.getValue(), post.getValue().getImageKey());
		assertEquals("at the beach", post.getValue().getDescription());
		assertSame(ali, post.getValue().getAppUser());

		InOrder order = inOrder(imageUploadValidator, imageStorage, imageCleanup, postRepository);
		order.verify(imageUploadValidator).requireAllowedType(eq(bytes), anyString());
		order.verify(imageStorage).put(key.getValue(), bytes, "image/jpeg");
		order.verify(imageCleanup).deleteOnRollback(key.getValue());
		order.verify(postRepository).save(post.getValue());
	}

	// Storage down: the request fails before any row is written, so there is
	// no post without an image and nothing to clean up.
	@Test
	void createPostWithUpload_savesNoPost_whenStorageFails() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		byte[] bytes = {1, 2, 3};
		MockMultipartFile image = new MockMultipartFile("image", "a.png", "image/png", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/png");
		doThrow(new StorageException("down", null)).when(imageStorage).put(anyString(), any(), anyString());

		// Act + Assert
		assertThrows(StorageException.class, () -> postService.createPostWithUpload("caption", image, "ali"));
		verify(postRepository, never()).save(any());
		verifyNoInteractions(imageCleanup);
	}

	// A post with no image can't be shown, so a missing file is a 400.
	@Test
	void createPostWithUpload_throwsBadRequest_whenImageIsMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));

		// Act + Assert
		assertThrows(BadRequestException.class, () -> postService.createPostWithUpload("caption", null, "ali"));
		verifyNoInteractions(postRepository, imageStorage);
	}

	// Browsers send an empty part when no file is picked; that is "missing" too.
	@Test
	void createPostWithUpload_throwsBadRequest_whenImageIsEmpty() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		MockMultipartFile empty = new MockMultipartFile("image", "", "image/png", new byte[0]);

		// Act + Assert
		assertThrows(BadRequestException.class, () -> postService.createPostWithUpload("caption", empty, "ali"));
		verifyNoInteractions(imageUploadValidator, postRepository, imageStorage);
	}

	// The image is checked before anything is stored or saved. Reordering would
	// store a rejected file, or leave a post with no image in the feed.
	@Test
	void createPostWithUpload_storesNothing_whenTypeIsRejected() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		byte[] bytes = {0x25, 0x50, 0x44, 0x46}; // "%PDF"
		MockMultipartFile pdf = new MockMultipartFile("image", "cv.pdf", "image/png", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenThrow(
		      new BadRequestException("The uploaded file must be a JPEG, PNG, GIF or WebP image."));

		// Act + Assert
		assertThrows(BadRequestException.class, () -> postService.createPostWithUpload("caption", pdf, "ali"));
		verifyNoInteractions(postRepository, imageStorage, imageCleanup);
	}

	// A token for a deleted account must be a 404 before the upload is read.
	@Test
	void createPostWithUpload_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());
		MockMultipartFile image = new MockMultipartFile("image", "a.png", "image/png", new byte[]{1});

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.createPostWithUpload("caption", image, "ghost"));
		verifyNoInteractions(imageUploadValidator, postRepository, imageStorage);
	}

	// =================================================================
	// ========================== GET BY ID ============================
	// =================================================================

	// The privacy check must be on the post's author.
	@Test
	void getPostById_returnsMappedPost_whenViewerCanSeeAuthor() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		when(followService.canView("bob", ali)).thenReturn(true);
		GetPostResponse response = mapsAlisPost();

		// Act
		GetPostResponse result = postService.getPostById(10L, "bob");

		// Assert
		assertSame(response, result);
	}

	// A direct link to a private account's post must be a 403 for strangers,
	// and the post must not even be mapped.
	@Test
	void getPostById_throwsForbidden_whenAuthorIsPrivateToViewer() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		when(followService.canView("bob", ali)).thenReturn(false);

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> postService.getPostById(10L, "bob"));
		verifyNoInteractions(mappingMethods);
	}

	// A deleted post must be a 404 before the privacy check.
	@Test
	void getPostById_throwsNotFound_whenPostDoesNotExist() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.getPostById(99L, "bob"));
		verifyNoInteractions(followService, mappingMethods);
	}

	// =================================================================
	// ========================== POST LISTS ===========================
	// =================================================================

	// Follower and account must reach the query in that order; swapped, it would
	// check whether the private account follows the caller.
	@Test
	void getPostsByPrivateAccountTheUserFollows_queriesWithFollowerThenAccount() {
		// Arrange
		when(postRepository.findPrivateAccountPostsIfFollowing("bob", "ali", pageable)).thenReturn(pageOfAlisPost());
		GetPostResponse response = mapsAlisPost();

		// Act
		Page<GetPostResponse> result = postService.getPostsByPrivateAccountTheUserFollows("bob", "ali", pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// The profile grid must use the viewer-aware query. The owner is the first
	// argument and the viewer the second; swapped, ali's profile would show bob's
	// posts.
	@Test
	void getPostsByUsername_usesVisibleQueryWithOwnerAndViewer() {
		// Arrange
		when(postRepository.findVisibleByOwnerUsername("ali", "bob", pageable)).thenReturn(pageOfAlisPost());
		GetPostResponse response = mapsAlisPost();

		// Act
		Page<GetPostResponse> result = postService.getPostsByUsername("ali", "bob", pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// Anonymous visitors (null viewer) get the visible-to query too, not an
	// unfiltered findAll that would include private accounts.
	@Test
	void getAllPosts_usesVisibleQuery_evenForAnonymousViewer() {
		// Arrange
		when(postRepository.findAllVisibleTo(null, pageable)).thenReturn(pageOfAlisPost());
		GetPostResponse response = mapsAlisPost();

		// Act
		Page<GetPostResponse> result = postService.getAllPosts(null, pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// The explore feed leaves out the caller's own posts.
	@Test
	void getAllPostsExcludingUser_queriesWithoutCaller() {
		// Arrange
		when(postRepository.findAllPostsExceptByCurrentUser("bob", pageable)).thenReturn(pageOfAlisPost());
		GetPostResponse response = mapsAlisPost();

		// Act
		Page<GetPostResponse> result = postService.getAllPostsExcludingUser("bob", pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// The "liked" tab lists posts the caller liked.
	@Test
	void getPostsLikedByUser_returnsLikedPosts() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postRepository.findPostsLikedByUser("bob", pageable)).thenReturn(pageOfAlisPost());
		GetPostResponse response = mapsAlisPost();

		// Act
		Page<GetPostResponse> result = postService.getPostslikedByUser("bob", pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// An unknown user must be a 404, not an empty tab.
	@Test
	void getPostsLikedByUser_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.getPostslikedByUser("ghost", pageable));
		verifyNoInteractions(postRepository);
	}

	// The "saved" tab lists posts the caller saved, not the ones they liked.
	@Test
	void getPostsSavedByUser_returnsSavedPosts() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postRepository.findPostsSavedByUser("bob", pageable)).thenReturn(pageOfAlisPost());
		GetPostResponse response = mapsAlisPost();

		// Act
		Page<GetPostResponse> result = postService.getPostsSavedByUser("bob", pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// An unknown user must be a 404, not an empty tab.
	@Test
	void getPostsSavedByUser_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.getPostsSavedByUser("ghost", pageable));
		verifyNoInteractions(postRepository);
	}

	// The home feed is keyed on the caller's id.
	@Test
	void getPostsByFollowings_returnsFeedForUserId() {
		// Arrange
		when(appUserRepository.findById(2L)).thenReturn(Optional.of(bob));
		when(postRepository.findPostsByFollowing(2L, pageable)).thenReturn(pageOfAlisPost());
		GetPostResponse response = mapsAlisPost();

		// Act
		Page<GetPostResponse> result = postService.getPostsByFollowings(2L, pageable);

		// Assert
		assertSame(response, result.getContent().get(0));
	}

	// An unknown id must be a 404, not an empty feed.
	@Test
	void getPostsByFollowings_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.getPostsByFollowings(99L, pageable));
		verifyNoInteractions(postRepository);
	}

	// The profile header's post count comes from the owner's username.
	@Test
	void getPostCount_countsUsersPosts() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.countByAppUserUsername("ali")).thenReturn(8L);

		// Act + Assert
		assertEquals(8L, postService.getPostCount("ali"));
	}

	// An unknown user must be a 404, not "0 posts".
	@Test
	void getPostCount_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.getPostCount("ghost"));
		verifyNoInteractions(postRepository);
	}

	// =================================================================
	// =========================== EDIT POST ===========================
	// =================================================================
	// The ownership check compares AppUser instances (!=), safe because one
	// persistence context has one instance per row. So owner tests reuse the same
	// `ali` the lookup returns.

	// A caption-only edit changes the text and timestamp and leaves the image
	// and its key alone.
	@Test
	void updatePostWithUpload_keepsKey_whenNoImageIsSent() throws IOException {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));

		// Act
		postService.updatePostWithUpload(10L, new EditPostWithUploadRequest("new caption", null), "ali");

		// Assert
		assertEquals("new caption", alisPost.getDescription());
		assertEquals("posts/old.png", alisPost.getImageKey());
		assertNotNull(alisPost.getUpdatedAt());
		verify(postRepository).save(alisPost);
		verifyNoInteractions(imageStorage, imageCleanup, imageUploadValidator);
	}

	// An empty file part counts as "no new image", so the old image stays.
	@Test
	void updatePostWithUpload_keepsImage_whenImageIsEmpty() throws IOException {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		MockMultipartFile empty = new MockMultipartFile("image", "", "image/png", new byte[0]);

		// Act
		postService.updatePostWithUpload(10L, new EditPostWithUploadRequest("new caption", empty), "ali");

		// Assert
		verify(postRepository).save(alisPost);
		verifyNoInteractions(imageStorage, imageCleanup, imageUploadValidator);
	}

	/*
	 * A new image goes under a new key, never over the old object: a rollback
	 * then deletes only the new one, and the old one goes only after the commit
	 * that stopped the row pointing at it.
	 */
	@Test
	void updatePostWithUpload_swapsToNewKey_andDeletesOldAfterCommit() throws IOException {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		byte[] bytes = {7, 7};
		MockMultipartFile image = new MockMultipartFile("image", "new.png", "image/png", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/gif");

		// Act
		postService.updatePostWithUpload(10L, new EditPostWithUploadRequest("new caption", image), "ali");

		// Assert
		String newKey = alisPost.getImageKey();
		assertThat(newKey).matches("posts/[0-9a-f-]{36}\\.gif");
		verify(imageStorage).put(newKey, bytes, "image/gif");
		verify(imageCleanup).deleteOnRollback(newKey);
		verify(imageCleanup).deleteAfterCommit("posts/old.png");
		verify(postRepository).save(alisPost);
	}

	// Only the author may edit. Without the check, anyone could rewrite another
	// user's caption or swap their image.
	@Test
	void updatePostWithUpload_throwsForbidden_whenCallerIsNotAuthor() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> postService.updatePostWithUpload(10L,
		      new EditPostWithUploadRequest("hacked", null), "bob"));
		assertEquals("old caption", alisPost.getDescription());
		verify(postRepository, never()).save(any());
		verifyNoInteractions(imageStorage, imageCleanup, imageUploadValidator);
	}

	// A rejected image must stop the whole edit: neither the image nor the post
	// is saved (the @Transactional rollback discards the caption set in memory).
	@Test
	void updatePostWithUpload_savesNothing_whenImageTypeIsRejected() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		byte[] bytes = {0x25, 0x50, 0x44, 0x46};
		MockMultipartFile pdf = new MockMultipartFile("image", "cv.pdf", "image/png", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenThrow(
		      new BadRequestException("The uploaded file must be a JPEG, PNG, GIF or WebP image."));

		// Act + Assert
		assertThrows(BadRequestException.class, () -> postService.updatePostWithUpload(10L,
		      new EditPostWithUploadRequest("new caption", pdf), "ali"));
		assertEquals("posts/old.png", alisPost.getImageKey());
		verify(postRepository, never()).save(any());
		verifyNoInteractions(imageStorage, imageCleanup);
	}

	// Editing a deleted post must be a 404.
	@Test
	void updatePostWithUpload_throwsNotFound_whenPostDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.updatePostWithUpload(99L,
		      new EditPostWithUploadRequest("caption", null), "ali"));
		verify(postRepository, never()).save(any());
	}

	// A token for a deleted account must be a 404 before the post is loaded.
	@Test
	void updatePostWithUpload_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.updatePostWithUpload(10L,
		      new EditPostWithUploadRequest("caption", null), "ghost"));
		verifyNoInteractions(postRepository);
	}

	// =================================================================
	// ========================== DELETE POST ==========================
	// =================================================================

	/*
	 * The notifications go BEFORE the post: the cleanup finds them through the
	 * comments and replies the post delete cascades away. InOrder pins that.
	 */
	@Test
	void deletePostByUser_deletesNotificationsThenPost_whenCallerIsAuthor() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));

		// Act
		postService.deletePostByUser("ali", 10L);

		// Assert
		InOrder order = inOrder(notificationService, postRepository);
		order.verify(notificationService).deleteAllForPost(10L);
		order.verify(postRepository).delete(alisPost);
	}

	// Storage has no cascade: the post's object is deleted once the delete commits.
	@Test
	void deletePostByUser_deletesTheImageAfterCommit() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));

		// Act
		postService.deletePostByUser("ali", 10L);

		// Assert
		verify(imageCleanup).deleteAfterCommit("posts/old.png");
	}

	// Only the author may delete, and a refused delete must not touch the
	// notifications either.
	@Test
	void deletePostByUser_throwsForbidden_whenCallerIsNotAuthor() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> postService.deletePostByUser("bob", 10L));
		verify(postRepository, never()).delete(any());
		verifyNoInteractions(notificationService, imageCleanup);
	}

	// Deleting twice must be a 404 the second time.
	@Test
	void deletePostByUser_throwsNotFound_whenPostDoesNotExist() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.deletePostByUser("ali", 99L));
		verifyNoInteractions(notificationService);
	}
}
