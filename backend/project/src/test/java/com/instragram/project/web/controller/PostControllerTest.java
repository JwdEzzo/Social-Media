package com.instragram.project.web.controller;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.controller.PostController;
import com.instragram.project.dto.post.request.EditPostWithUploadRequest;
import com.instragram.project.dto.post.response.GetPostResponse;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.PostImage;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.service.PostService;
import com.instragram.project.web.WebLayerTestBase;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.multipart.MultipartFile;

@WebMvcTest(PostController.class)
class PostControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/posts";

	@MockitoBean
	private PostService postService;

	@MockitoBean
	private AppUserRepository appUserRepository;

	private static GetPostResponse post5() {
		GetPostResponse post = new GetPostResponse();
		post.setId(5L);
		post.setUsername("bobby123");
		post.setImageUrl("/api/instagram/posts/image/5");
		post.setDescription("Sunset");
		return post;
	}

	private static Page<GetPostResponse> onePostPage() {
		return new PageImpl<>(List.of(post5()), PageRequest.of(0, 10), 1);
	}

	// ------------------------------------------------------------------ upload

	// Caption, image and the caller's name all reach the service; 204. The file
	// is captured to prove it arrives as sent (name and bytes).
	@Test
	void uploadPost_returns204AndPassesPartsAndCaller() throws Exception {
		// Arrange
		MockMultipartFile image = new MockMultipartFile("image", "beach.jpg", "image/jpeg", new byte[]{4, 5, 6});

		// Act
		mockMvc.perform(multipart(BASE + "/upload").file(image).param("description", "Sunset").with(user("alice001")))
		       .andExpect(status().isNoContent());

		// Assert
		ArgumentCaptor<MultipartFile> file = ArgumentCaptor.forClass(MultipartFile.class);
		verify(postService).createPostWithUpload(eq("Sunset"), file.capture(), eq("alice001"));
		assertEquals("beach.jpg", file.getValue().getOriginalFilename());
		assertArrayEquals(new byte[]{4, 5, 6}, file.getValue().getBytes());
	}

	// B48: a post without its image is a 400 naming the part, not a 500, and the
	// service is never asked to create an image-less post.
	@Test
	void uploadPost_returns400AndSkipsService_whenImagePartMissing() throws Exception {
		// Act + Assert
		mockMvc.perform(multipart(BASE + "/upload").param("description", "Sunset").with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.message").value("The required part 'image' is missing."));

		verifyNoInteractions(postService);
	}

	// The caption is required too (an empty one is allowed, a missing one is not).
	@Test
	void uploadPost_returns400AndSkipsService_whenDescriptionMissing() throws Exception {
		// Arrange
		MockMultipartFile image = new MockMultipartFile("image", "beach.jpg", "image/jpeg", new byte[]{1});

		// Act + Assert
		mockMvc.perform(multipart(BASE + "/upload").file(image).with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.message").value("The required parameter 'description' is missing."));

		verifyNoInteractions(postService);
	}

	// The @Size on the caption param: 256 characters is a 400 keyed by
	// "description", before the service.
	@Test
	void uploadPost_returns400AndSkipsService_whenCaptionTooLong() throws Exception {
		// Arrange
		MockMultipartFile image = new MockMultipartFile("image", "beach.jpg", "image/jpeg", new byte[]{1});

		// Act + Assert
		mockMvc.perform(multipart(BASE + "/upload").file(image)
		                                           .param("description", "x".repeat(256))
		                                           .with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.description[0]").value("Caption must be at most 255 characters"));

		verifyNoInteractions(postService);
	}

	// ------------------------------------------------- public reads (viewer hand-off)

	/*
	 * Viewer hand-off, anonymous row. getPostById is a public GET, and the
	 * service's privacy check treats a null viewer as "logged out" (private
	 * accounts hidden). Catches getViewerUsername returning something else for an
	 * anonymous caller, e.g. "anonymousUser" from an AnonymousAuthenticationToken,
	 * which the service would look up as a real username. The response is checked
	 * for imageData: the post's bytes are served by /image/{id}, never inlined.
	 */
	@Test
	void getPostById_passesNullViewer_whenAnonymous() throws Exception {
		// Arrange
		when(postService.getPostById(5L, null)).thenReturn(post5());

		// Act
		mockMvc.perform(get(BASE + "/get-by-id/5"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.id").value(5))
		       .andExpect(jsonPath("$.username").value("bobby123"))
		       .andExpect(jsonPath("$.imageUrl").value("/api/instagram/posts/image/5"))
		       .andExpect(jsonPath("$.description").value("Sunset"))
		       .andExpect(jsonPath("$.imageData").doesNotExist());

		// Assert
		verify(postService).getPostById(5L, null);
	}

	// Viewer hand-off, logged-in row: the caller's name is passed, so a follower
	// sees a private account's post. Catches a constant null viewer.
	@Test
	void getPostById_passesCallerAsViewer_whenAuthenticated() throws Exception {
		// Arrange
		when(postService.getPostById(5L, "alice001")).thenReturn(post5());

		// Act + Assert
		mockMvc.perform(get(BASE + "/get-by-id/5").with(user("alice001"))).andExpect(status().isOk());
		verify(postService).getPostById(5L, "alice001");
	}

	// One service exception for this controller: the advice applies (404 JSON).
	@Test
	void getPostById_returns404_whenServiceThrowsNotFound() throws Exception {
		// Arrange
		when(postService.getPostById(99L, null)).thenThrow(new NotFoundException("Post not found."));

		// Act + Assert
		mockMvc.perform(get(BASE + "/get-by-id/99"))
		       .andExpect(status().isNotFound())
		       .andExpect(jsonPath("$.message").value("Post not found."));
	}

	// Feed, anonymous row: null viewer, and the @PageableDefault (size 10, newest
	// first). The response is a PagedModel.
	@Test
	void getAllPosts_passesNullViewerAndDefaultPageable_whenAnonymous() throws Exception {
		// Arrange
		when(postService.getAllPosts(isNull(), any())).thenReturn(onePostPage());

		// Act
		mockMvc.perform(get(BASE))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].id").value(5))
		       .andExpect(jsonPath("$.content[0].imageData").doesNotExist())
		       .andExpect(jsonPath("$.page.totalElements").value(1));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(postService).getAllPosts(isNull(), pageable.capture());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.DESC, "createdAt"), pageable.getValue().getSort());
	}

	// Feed, logged-in row, with the client's paging passed through.
	@Test
	void getAllPosts_passesCallerAndClientPageable_whenAuthenticated() throws Exception {
		// Arrange
		when(postService.getAllPosts(eq("alice001"), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE).param("page", "1")
		                         .param("size", "5")
		                         .param("sort", "createdAt,asc")
		                         .with(user("alice001")))
		       .andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(postService).getAllPosts(eq("alice001"), pageable.capture());
		assertEquals(1, pageable.getValue().getPageNumber());
		assertEquals(5, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.ASC, "createdAt"), pageable.getValue().getSort());
	}

	// size=1000 is clamped to the configured max of 100.
	@Test
	void getAllPosts_clampsPageSizeTo100() throws Exception {
		// Arrange
		when(postService.getAllPosts(any(), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE).param("size", "1000")).andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(postService).getAllPosts(isNull(), pageable.capture());
		assertEquals(100, pageable.getValue().getPageSize());
	}

	// PostController has no @SortableBy, so the interceptor allows only the
	// @PageableDefault sort (createdAt). Any other field is a 400 before the
	// service.
	@Test
	void getAllPosts_returns400AndSkipsService_whenSortFieldNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get(BASE).param("sort", "appUser.email")).andExpect(status().isBadRequest());

		verifyNoInteractions(postService);
	}

	// A user's grid, anonymous row: owner from the path, null viewer.
	@Test
	void getPostsByUsername_passesOwnerAndNullViewer_whenAnonymous() throws Exception {
		// Arrange
		when(postService.getPostsByUsername(eq("bobby123"), isNull(), any())).thenReturn(onePostPage());

		// Act + Assert
		mockMvc.perform(get(BASE + "/user/bobby123"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].username").value("bobby123"));
		verify(postService).getPostsByUsername(eq("bobby123"), isNull(), any());
	}

	// A user's grid, logged-in row: owner and viewer are separate arguments.
	// Catches them being swapped (the privacy check would run backwards).
	@Test
	void getPostsByUsername_passesOwnerAndCaller_whenAuthenticated() throws Exception {
		// Arrange
		when(postService.getPostsByUsername(eq("bobby123"), eq("alice001"), any())).thenReturn(Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/user/bobby123").with(user("alice001"))).andExpect(status().isOk());
		verify(postService).getPostsByUsername(eq("bobby123"), eq("alice001"), any());
	}

	// Public count: the path username reaches the service, the number comes back
	// as the body.
	@Test
	void getPostCount_returnsCountForUsername() throws Exception {
		// Arrange
		when(postService.getPostCount("bobby123")).thenReturn(12L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/user/bobby123/count")).andExpect(status().isOk()).andExpect(jsonPath("$").value(12));
	}

	// ------------------------------------------------------------- post image

	// Public image: bytes as stored, the stored type and an exact length.
	@Test
	void getPostImage_returnsBytesWithStoredTypeAndLength() throws Exception {
		// Arrange
		PostImage image = new PostImage();
		image.setImageData(new byte[]{(byte) 0x89, 0x50, 0x4E});
		image.setImageType("image/png");
		when(postService.getPostImage(5L)).thenReturn(image);

		// Act + Assert
		mockMvc.perform(get(BASE + "/image/5"))
		       .andExpect(status().isOk())
		       .andExpect(header().string("Content-Type", "image/png"))
		       .andExpect(header().string("Content-Length", "3"))
		       .andExpect(content().bytes(new byte[]{(byte) 0x89, 0x50, 0x4E}));
	}

	// No stored type: application/octet-stream, not a 500 from parsing null.
	@Test
	void getPostImage_fallsBackToOctetStream_whenStoredTypeIsNull() throws Exception {
		// Arrange
		PostImage image = new PostImage();
		image.setImageData(new byte[]{1});
		when(postService.getPostImage(5L)).thenReturn(image);

		// Act + Assert
		mockMvc.perform(get(BASE + "/image/5"))
		       .andExpect(status().isOk())
		       .andExpect(header().string("Content-Type", "application/octet-stream"))
		       .andExpect(header().string("Content-Length", "1"));
	}

	// -------------------------------------------------- caller's own lists

	// Private account's posts: the caller (follower) and the path (account) are
	// passed in that order.
	@Test
	void getPostsByPrivateAccount_passesCallerThenAccount() throws Exception {
		// Arrange
		when(postService.getPostsByPrivateAccountTheUserFollows(eq("alice001"), eq("bobby123"), any())).thenReturn(
		      Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/private-account/bobby123").with(user("alice001"))).andExpect(status().isOk());
		verify(postService).getPostsByPrivateAccountTheUserFollows(eq("alice001"), eq("bobby123"), any());
	}

	// "Excluded" feed: everyone's posts but the caller's, so the caller's name is
	// what gets excluded.
	@Test
	void getAllPostsExcludingCurrentUser_passesCaller() throws Exception {
		// Arrange
		when(postService.getAllPostsExcludingUser(eq("alice001"), any())).thenReturn(Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/excluded").with(user("alice001"))).andExpect(status().isOk());
		verify(postService).getAllPostsExcludingUser(eq("alice001"), any());
	}

	// "Liked by me": the caller's likes, never a path user's.
	@Test
	void getPostsLikedByCurrentUser_passesCaller() throws Exception {
		// Arrange
		when(postService.getPostslikedByUser(eq("alice001"), any())).thenReturn(Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/liked-by-me").with(user("alice001"))).andExpect(status().isOk());
		verify(postService).getPostslikedByUser(eq("alice001"), any());
	}

	// "Saved by me": saves are private, so only the caller's own list.
	@Test
	void getPostsSavedByCurrentUser_passesCaller() throws Exception {
		// Arrange
		when(postService.getPostsSavedByUser(eq("alice001"), any())).thenReturn(Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/saved-by-me").with(user("alice001"))).andExpect(status().isOk());
		verify(postService).getPostsSavedByUser(eq("alice001"), any());
	}

	// Following feed: the controller resolves the caller to an id itself and
	// passes the id (not the name) to the service.
	@Test
	void getFollowingPosts_passesCallersId_whenUserExists() throws Exception {
		// Arrange
		AppUser alice = new AppUser();
		alice.setId(7L);
		when(appUserRepository.findByUsername("alice001")).thenReturn(Optional.of(alice));
		when(postService.getPostsByFollowings(eq(7L), any())).thenReturn(onePostPage());

		// Act + Assert
		mockMvc.perform(get(BASE + "/my-followers").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].id").value(5));
		verify(postService).getPostsByFollowings(eq(7L), any());
	}

	/*
	 * Controller-only logic: a principal whose row is gone means a stale token,
	 * answered with a bare 401 (the frontend logs out) rather than a 404. The
	 * service must not run with a missing id (verifyNoInteractions).
	 */
	@Test
	void getFollowingPosts_returns401AndSkipsService_whenCallerRowIsGone() throws Exception {
		// Arrange
		when(appUserRepository.findByUsername("alice001")).thenReturn(Optional.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/my-followers").with(user("alice001")))
		       .andExpect(status().isUnauthorized())
		       .andExpect(content().string(""));

		verifyNoInteractions(postService);
	}

	// ------------------------------------------------------------ edit / delete

	/*
	 * Edit is a multipart PUT bound to EditPostWithUploadRequest (a
	 * @ModelAttribute, not a JSON body). Both form fields land on the DTO, and the
	 * post id and the caller's name reach the service, which does the ownership
	 * check. 204.
	 */
	@Test
	void editPost_returns204AndBindsFormToRequest() throws Exception {
		// Arrange
		MockMultipartFile image = new MockMultipartFile("image", "new.jpg", "image/jpeg", new byte[]{3, 3});

		// Act
		mockMvc.perform(multipart(HttpMethod.PUT, BASE + "/edit-with-upload/5").file(image)
		                                                                       .param("description", "New caption")
		                                                                       .with(user("alice001")))
		       .andExpect(status().isNoContent());

		// Assert
		ArgumentCaptor<EditPostWithUploadRequest> sent = ArgumentCaptor.forClass(EditPostWithUploadRequest.class);
		verify(postService).updatePostWithUpload(eq(5L), sent.capture(), eq("alice001"));
		assertEquals("New caption", sent.getValue().getDescription());
		assertEquals("new.jpg", sent.getValue().getImage().getOriginalFilename());
	}

	// The image is optional on edit (keep the current one): no part means a null
	// image on the DTO, and the request still succeeds.
	@Test
	void editPost_passesNullImage_whenNoImageSent() throws Exception {
		// Act
		mockMvc.perform(multipart(HttpMethod.PUT, BASE + "/edit-with-upload/5").param("description", "Only text")
		                                                                       .with(user("alice001")))
		       .andExpect(status().isNoContent());

		// Assert
		ArgumentCaptor<EditPostWithUploadRequest> sent = ArgumentCaptor.forClass(EditPostWithUploadRequest.class);
		verify(postService).updatePostWithUpload(eq(5L), sent.capture(), eq("alice001"));
		assertNull(sent.getValue().getImage());
	}

	// @Valid on the edit form: a 256-character caption is a 400 on
	// "description", before the service.
	@Test
	void editPost_returns400AndSkipsService_whenCaptionTooLong() throws Exception {
		// Act + Assert
		mockMvc.perform(multipart(HttpMethod.PUT, BASE + "/edit-with-upload/5").param("description", "x".repeat(256))
		                                                                       .with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.description[0]").value("Caption must be at most 255 characters"));

		verifyNoInteractions(postService);
	}

	// Delete: 204, with the caller's name and the post id (in the service's
	// argument order) so the service can check ownership.
	@Test
	void deletePost_returns204AndPassesCallerAndId() throws Exception {
		// Act + Assert
		mockMvc.perform(delete(BASE + "/delete/5").with(user("alice001"))).andExpect(status().isNoContent());

		verify(postService).deletePostByUser("alice001", 5L);
	}
}
