package com.instragram.project.web.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.controller.CommentController;
import com.instragram.project.dto.comment.request.EditCommentRequest;
import com.instragram.project.dto.comment.request.WriteCommentRequest;
import com.instragram.project.dto.comment.response.GetCommentResponse;
import com.instragram.project.dto.user.response.GetUserResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.service.CommentService;
import com.instragram.project.web.WebLayerTestBase;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WebMvcTest(CommentController.class)
class CommentControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/comments";

	@MockitoBean
	private CommentService commentService;

	@MockitoBean
	private PostRepository postRepository;

	@MockitoBean
	private MappingMethods mappingMethods;

	/** The entity as the repository returns it: its author carries the hash. */
	private static Comment commentEntity() {
		AppUser author = new AppUser();
		author.setId(2L);
		author.setUsername("bobby123");
		author.setEmail("bob@example.com");
		author.setPassword("$2a$10$hashhashhash");
		Comment comment = new Comment();
		comment.setId(7L);
		comment.setContent("Nice shot");
		comment.setAppUser(author);
		return comment;
	}

	private static GetCommentResponse commentResponse() {
		GetUserResponse author = new GetUserResponse(2L, "bobby123", "hi",
		      "/api/instagram/users/id/2/profile-image/preview", AccountStatus.PUBLIC, LocalDateTime.of(2026, 1, 2, 3, 4),
		      null);
		return new GetCommentResponse(7L, "Nice shot", LocalDateTime.of(2026, 3, 4, 5, 6), author);
	}

	// ------------------------------------------------------------------ create

	// Body fields and the caller's name reach the service; 201 with no body.
	// Catches ok() in place of CREATED and a renamed JSON field (the body is
	// hand-written, as the frontend sends it).
	@Test
	void createComment_returns201AndPassesBodyAndCaller() throws Exception {
		// Act
		mockMvc.perform(post(BASE + "/create-comment").contentType(MediaType.APPLICATION_JSON).content("""
		      {"content": "Nice shot", "postId": 5}
		      """).with(user("alice001"))).andExpect(status().isCreated()).andExpect(content().string(""));

		// Assert
		ArgumentCaptor<WriteCommentRequest> sent = ArgumentCaptor.forClass(WriteCommentRequest.class);
		verify(commentService).createComment(sent.capture(), eq("alice001"));
		assertEquals("Nice shot", sent.getValue().getContent());
		assertEquals(5L, sent.getValue().getPostId());
	}

	// @Valid wiring: a blank comment is a 400 keyed by field, before the service.
	@Test
	void createComment_returns400AndSkipsService_whenContentBlank() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/create-comment").contentType(MediaType.APPLICATION_JSON).content("""
		      {"content": "  ", "postId": 5}
		      """).with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.content[0]").value("Content is required"));

		verifyNoInteractions(commentService);
	}

	// ------------------------------------------------------------- comment count

	// Viewer hand-off, anonymous row: a public GET passes a null viewer, which the
	// service's privacy check reads as "logged out". The count is the body.
	@Test
	void getCommentCount_passesNullViewer_whenAnonymous() throws Exception {
		// Arrange
		when(postRepository.existsById(5L)).thenReturn(true);
		when(commentService.getCommentCount(5L, null)).thenReturn(3L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5/comment-count")).andExpect(status().isOk()).andExpect(jsonPath("$").value(3));
		verify(commentService).getCommentCount(5L, null);
	}

	// Viewer hand-off, logged-in row: a follower of a private account gets the
	// real count. Catches a constant null viewer.
	@Test
	void getCommentCount_passesCallerAsViewer_whenAuthenticated() throws Exception {
		// Arrange
		when(postRepository.existsById(5L)).thenReturn(true);
		when(commentService.getCommentCount(5L, "alice001")).thenReturn(3L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5/comment-count").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(3));
		verify(commentService).getCommentCount(5L, "alice001");
	}

	/*
	 * The existence check lives in the controller, not the service: an unknown
	 * post is a bare 404 (empty body, not the ApiResponse JSON) and the service is
	 * never asked to count. verifyNoInteractions is the assertion because the
	 * point is the order: without the check, the service would answer 0 for a
	 * post that does not exist, and the frontend could not tell a deleted post
	 * from one nobody commented on.
	 */
	@Test
	void getCommentCount_returns404AndSkipsService_whenPostMissing() throws Exception {
		// Arrange
		when(postRepository.existsById(99L)).thenReturn(false);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/99/comment-count"))
		       .andExpect(status().isNotFound())
		       .andExpect(content().string(""));

		verifyNoInteractions(commentService);
	}

	// ------------------------------------------------------------ comment list

	/*
	 * Anonymous row of the list: null viewer, the @PageableDefault (size 10,
	 * newest first), and the response shape. The service returns entities and
	 * the controller maps each one through MappingMethods (mocked here, so the
	 * stub is what proves the mapping runs). The author in the entity has an
	 * email and a password hash: asserting both absent catches a change that
	 * serialises the Comment entity, or its AppUser, instead of the DTO. The
	 * post relation is absent for the same reason (it would drag the whole post
	 * and its owner along).
	 */
	@Test
	void getComments_passesNullViewerAndDefaultPageable_whenAnonymous() throws Exception {
		// Arrange
		Comment entity = commentEntity();
		Page<Comment> page = new PageImpl<>(List.of(entity), PageRequest.of(0, 10), 1);
		when(commentService.findByPostId(eq(5L), isNull(), any())).thenReturn(page);
		when(mappingMethods.convertCommentEntityToGetCommentResponse(entity)).thenReturn(commentResponse());

		// Act
		mockMvc.perform(get(BASE + "/post/5"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].id").value(7))
		       .andExpect(jsonPath("$.content[0].content").value("Nice shot"))
		       .andExpect(jsonPath("$.content[0].createdAt").value("2026-03-04T05:06:00"))
		       .andExpect(jsonPath("$.content[0].appUser.username").value("bobby123"))
		       .andExpect(jsonPath("$.content[0].appUser.password").doesNotExist())
		       .andExpect(jsonPath("$.content[0].appUser.email").doesNotExist())
		       .andExpect(jsonPath("$.content[0].appUser.tokenVersion").doesNotExist())
		       .andExpect(jsonPath("$.content[0].post").doesNotExist())
		       .andExpect(jsonPath("$.page.totalElements").value(1));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(commentService).findByPostId(eq(5L), isNull(), pageable.capture());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.DESC, "createdAt"), pageable.getValue().getSort());
	}

	// Logged-in row, with the client's paging passed through.
	@Test
	void getComments_passesCallerAndClientPageable_whenAuthenticated() throws Exception {
		// Arrange
		when(commentService.findByPostId(eq(5L), eq("alice001"), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/post/5").param("page", "2")
		                                     .param("size", "20")
		                                     .param("sort", "createdAt,asc")
		                                     .with(user("alice001")))
		       .andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(commentService).findByPostId(eq(5L), eq("alice001"), pageable.capture());
		assertEquals(2, pageable.getValue().getPageNumber());
		assertEquals(20, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.ASC, "createdAt"), pageable.getValue().getSort());
	}

	// size=1000 is clamped to the configured max of 100.
	@Test
	void getComments_clampsPageSizeTo100() throws Exception {
		// Arrange
		when(commentService.findByPostId(any(), any(), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/post/5").param("size", "1000")).andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(commentService).findByPostId(eq(5L), isNull(), pageable.capture());
		assertEquals(100, pageable.getValue().getPageSize());
	}

	// No @SortableBy, so only the @PageableDefault field (createdAt) may be
	// sorted on. Sorting by the author's email would let a caller probe it
	// through the order; it is a 400 before the service.
	@Test
	void getComments_returns400AndSkipsService_whenSortFieldNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5").param("sort", "appUser.email")).andExpect(status().isBadRequest());

		verifyNoInteractions(commentService);
	}

	// -------------------------------------------------------------------- edit

	// Path id, body and caller reach the service. The code answers 200 with an
	// empty body (PostController's edit answers 204); pinned as it is.
	@Test
	void editComment_returns200AndPassesIdBodyAndCaller() throws Exception {
		// Act
		mockMvc.perform(put(BASE + "/edit-comment/7").contentType(MediaType.APPLICATION_JSON).content("""
		      {"content": "Edited"}
		      """).with(user("alice001"))).andExpect(status().isOk()).andExpect(content().string(""));

		// Assert
		ArgumentCaptor<EditCommentRequest> sent = ArgumentCaptor.forClass(EditCommentRequest.class);
		verify(commentService).editComment(eq(7L), sent.capture(), eq("alice001"));
		assertEquals("Edited", sent.getValue().getContent());
	}

	// @Valid wiring on the edit body: 256 characters is a 400, before the service.
	@Test
	void editComment_returns400AndSkipsService_whenContentTooLong() throws Exception {
		// Arrange
		String body = "{\"content\": \"" + "x".repeat(256) + "\"}";

		// Act + Assert
		mockMvc.perform(put(BASE + "/edit-comment/7").contentType(MediaType.APPLICATION_JSON)
		                                             .content(body)
		                                             .with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.content[0]").value("Comment must be at most 255 characters"));

		verifyNoInteractions(commentService);
	}

	// ------------------------------------------------------------------ delete

	// Path id and caller reach the service (it decides whether the caller owns the
	// comment or the post); 204.
	@Test
	void deleteComment_returns204AndPassesIdAndCaller() throws Exception {
		// Act + Assert
		mockMvc.perform(delete(BASE + "/delete-comment/7").with(user("alice001"))).andExpect(status().isNoContent());

		verify(commentService).deleteCommentByPostOrCommentOwner(7L, "alice001");
	}

	// One service exception for this controller: the advice applies (403 JSON
	// when the caller owns neither the comment nor the post).
	@Test
	void deleteComment_returns403_whenServiceThrowsForbidden() throws Exception {
		// Arrange
		doThrow(new ForbiddenException("You cannot delete this comment.")).when(commentService)
		                                                                  .deleteCommentByPostOrCommentOwner(7L,
		                                                                        "mallory9");

		// Act + Assert
		mockMvc.perform(delete(BASE + "/delete-comment/7").with(user("mallory9")))
		       .andExpect(status().isForbidden())
		       .andExpect(jsonPath("$.success").value(false))
		       .andExpect(jsonPath("$.message").value("You cannot delete this comment."));
	}
}
