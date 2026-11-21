package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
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
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostImage;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostImageRepository;
import com.instragram.project.repository.PostRepository;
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
 * Every collaborator is a mock. {@link MappingMethods} is mocked, so these tests
 * only check which post reaches the converter; its real code is tested in
 * {@code MappingMethodsTest}. The privacy rules live in two places that are
 * tested elsewhere: {@link FollowService#canView} ({@code FollowServiceTest})
 * and the {@code VISIBLE_TO_VIEWER} JPQL in {@code PostRepository} (checked at
 * startup, not unit-testable). The list methods here are pass-throughs, so
 * their tests only prove the right query gets the right arguments: each stub
 * matches exact arguments, and a wrong query or argument leaves it unused,
 * which strict stubs fails.
 * <p>
 * The cast: ali (id 1) owns post 10, bob (id 2) is someone else.
 */
@ExtendWith(MockitoExtension.class)
class PostServiceTest {

	@Mock
	PostRepository postRepository;
	@Mock
	PostImageRepository postImageRepository;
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
	 * The post belongs to the caller and its image row points at it. The
	 * client claims "text/plain" while the validator detects "image/jpeg", so
	 * storing the client's type instead of the detected one (the B23 hole) would
	 * fail the imageType check. Post and PostImage are built inside the
	 * service, so captors are the only way to read them.
	 */
	@Test
	void createPostWithUpload_savesPostAndImageWithDetectedType() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		byte[] bytes = {1, 2, 3};
		MockMultipartFile image = new MockMultipartFile("image", "beach.jpg", "text/plain", bytes);
		// anyString(): the message wording is not what this test is about
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/jpeg");

		// Act
		postService.createPostWithUpload("at the beach", image, "ali");

		// Assert
		ArgumentCaptor<Post> post = ArgumentCaptor.forClass(Post.class);
		verify(postRepository).save(post.capture());
		assertEquals("at the beach", post.getValue().getDescription());
		assertSame(ali, post.getValue().getAppUser());

		ArgumentCaptor<PostImage> postImage = ArgumentCaptor.forClass(PostImage.class);
		verify(postImageRepository).save(postImage.capture());
		assertSame(post.getValue(), postImage.getValue().getPost());
		assertSame(bytes, postImage.getValue().getImageData());
		assertEquals("beach.jpg", postImage.getValue().getImageName());
		assertEquals("image/jpeg", postImage.getValue().getImageType());
		assertEquals(3L, postImage.getValue().getImageSize());
	}

	// A post with no image can't be shown, so a missing file is a 400.
	@Test
	void createPostWithUpload_throwsBadRequest_whenImageIsMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));

		// Act + Assert
		assertThrows(BadRequestException.class, () -> postService.createPostWithUpload("caption", null, "ali"));
		verifyNoInteractions(postRepository, postImageRepository);
	}

	// Browsers send an empty part when no file is picked; that is "missing" too.
	@Test
	void createPostWithUpload_throwsBadRequest_whenImageIsEmpty() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		MockMultipartFile empty = new MockMultipartFile("image", "", "image/png", new byte[0]);

		// Act + Assert
		assertThrows(BadRequestException.class, () -> postService.createPostWithUpload("caption", empty, "ali"));
		verifyNoInteractions(imageUploadValidator, postRepository, postImageRepository);
	}

	// The image is checked before the post is saved. Reordering would leave a
	// post with no image in the feed whenever a file is rejected.
	@Test
	void createPostWithUpload_savesNothing_whenImageTypeIsRejected() {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		byte[] bytes = {0x25, 0x50, 0x44, 0x46}; // "%PDF"
		MockMultipartFile pdf = new MockMultipartFile("image", "cv.pdf", "image/png", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenThrow(
		      new BadRequestException("The uploaded file must be a JPEG, PNG, GIF or WebP image."));

		// Act + Assert
		assertThrows(BadRequestException.class, () -> postService.createPostWithUpload("caption", pdf, "ali"));
		verifyNoInteractions(postRepository, postImageRepository);
	}

	// A token for a deleted account must be a 404 before the upload is read.
	@Test
	void createPostWithUpload_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());
		MockMultipartFile image = new MockMultipartFile("image", "a.png", "image/png", new byte[]{1});

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.createPostWithUpload("caption", image, "ghost"));
		verifyNoInteractions(imageUploadValidator, postRepository, postImageRepository);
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
	// The ownership check compares AppUser instances (!=), which is safe in
	// production because one persistence context hands out one instance per
	// row. So the owner tests give the post the very same `ali` object the user
	// lookup returns; a lookalike copy would be rejected as a stranger.

	// A caption-only edit changes the text and timestamp and leaves the image
	// tables alone.
	@Test
	void updatePostWithUpload_updatesCaptionOnly_whenNoImageIsSent() throws IOException {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));

		// Act
		postService.updatePostWithUpload(10L, new EditPostWithUploadRequest("new caption", null), "ali");

		// Assert
		assertEquals("new caption", alisPost.getDescription());
		assertNotNull(alisPost.getUpdatedAt());
		verify(postRepository).save(alisPost);
		verifyNoInteractions(postImageRepository, imageUploadValidator);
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
		verifyNoInteractions(postImageRepository, imageUploadValidator);
	}

	// A new image overwrites the existing row. Saving a second row would make
	// findByPostId fail for that post from then on.
	@Test
	void updatePostWithUpload_replacesExistingImage_whenImageIsSent() throws IOException {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		byte[] bytes = {7, 7};
		MockMultipartFile image = new MockMultipartFile("image", "new.gif", "image/gif", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/gif");
		PostImage existing = new PostImage();
		existing.setImageName("old.png");
		when(postImageRepository.findByPostId(10L)).thenReturn(Optional.of(existing));

		// Act
		postService.updatePostWithUpload(10L, new EditPostWithUploadRequest("new caption", image), "ali");

		// Assert
		verify(postImageRepository).save(existing);
		assertSame(alisPost, existing.getPost());
		assertSame(bytes, existing.getImageData());
		assertEquals("new.gif", existing.getImageName());
		assertEquals("image/gif", existing.getImageType());
		verify(postRepository).save(alisPost);
	}

	// Older posts may have lost their image row. An edit with an image must
	// create one rather than fail.
	@Test
	void updatePostWithUpload_createsImageRow_whenPostHasNone() throws IOException {
		// Arrange
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));
		byte[] bytes = {7, 7};
		MockMultipartFile image = new MockMultipartFile("image", "new.png", "image/png", bytes);
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenReturn("image/png");
		when(postImageRepository.findByPostId(10L)).thenReturn(Optional.empty());

		// Act
		postService.updatePostWithUpload(10L, new EditPostWithUploadRequest(null, image), "ali");

		// Assert
		ArgumentCaptor<PostImage> saved = ArgumentCaptor.forClass(PostImage.class);
		verify(postImageRepository).save(saved.capture());
		assertSame(alisPost, saved.getValue().getPost());
		assertSame(bytes, saved.getValue().getImageData());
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
		verifyNoInteractions(postImageRepository, imageUploadValidator);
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
		when(postImageRepository.findByPostId(10L)).thenReturn(Optional.of(new PostImage()));
		when(imageUploadValidator.requireAllowedType(eq(bytes), anyString())).thenThrow(
		      new BadRequestException("The uploaded file must be a JPEG, PNG, GIF or WebP image."));

		// Act + Assert
		assertThrows(BadRequestException.class, () -> postService.updatePostWithUpload(10L,
		      new EditPostWithUploadRequest("new caption", pdf), "ali"));
		verify(postImageRepository, never()).save(any());
		verify(postRepository, never()).save(any());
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
	 * The author's delete clears the post's notifications BEFORE deleting the
	 * post. The cleanup finds them through the post's comments and replies,
	 * which the post delete cascades away, so the other order would leave
	 * orphaned "liked your comment" notifications behind. InOrder pins that.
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

	// Only the author may delete, and a refused delete must not touch the
	// notifications either.
	@Test
	void deletePostByUser_throwsForbidden_whenCallerIsNotAuthor() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> postService.deletePostByUser("bob", 10L));
		verify(postRepository, never()).delete(any());
		verifyNoInteractions(notificationService);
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

	// The unchecked delete (no endpoint uses it) deletes the post it was asked
	// for.
	@Test
	void deletePost_deletesPost_whenItExists() {
		// Arrange
		when(postRepository.findById(10L)).thenReturn(Optional.of(alisPost));

		// Act
		postService.deletePost(10L);

		// Assert
		verify(postRepository).delete(alisPost);
	}

	// An unknown id must be a 404, not a silent no-op.
	@Test
	void deletePost_throwsNotFound_whenPostDoesNotExist() {
		// Arrange
		when(postRepository.findById(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.deletePost(99L));
		verify(postRepository, never()).delete(any());
	}

	// deleteAllPosts (no endpoint uses it) wipes the table.
	@Test
	void deleteAllPosts_deletesEveryPost() {
		// Act
		postService.deleteAllPosts();

		// Assert
		verify(postRepository).deleteAll();
	}

	// =================================================================
	// ========================== POST IMAGE ===========================
	// =================================================================

	// The image endpoint needs bytes and type from one row, so the service
	// returns the row itself.
	@Test
	void getPostImage_returnsStoredImage_whenItExists() {
		// Arrange
		PostImage image = new PostImage();
		when(postImageRepository.findByPostId(10L)).thenReturn(Optional.of(image));

		// Act + Assert
		assertSame(image, postService.getPostImage(10L));
	}

	// A post without an image row must be a 404, not an NPE in the controller.
	@Test
	void getPostImage_throwsNotFound_whenNoImageIsStored() {
		// Arrange
		when(postImageRepository.findByPostId(99L)).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> postService.getPostImage(99L));
	}
}
