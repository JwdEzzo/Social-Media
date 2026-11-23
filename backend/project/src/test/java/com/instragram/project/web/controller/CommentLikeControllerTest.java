package com.instragram.project.web.controller;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.controller.CommentLikeController;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.service.CommentLikeService;
import com.instragram.project.web.WebLayerTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Same shape as {@link PostLikeControllerTest}; see its Javadoc. */
@WebMvcTest(CommentLikeController.class)
class CommentLikeControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/comment-likes";

	@MockitoBean
	private CommentLikeService commentLikeService;

	// The liker is the caller, the comment comes from the path; 204 with no body.
	@Test
	void toggleLike_returns204AndPassesCallerAndCommentId() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/comment/7").with(user("alice001")))
		       .andExpect(status().isNoContent())
		       .andExpect(content().string(""));

		verify(commentLikeService).toggleLike("alice001", 7L);
	}

	// One service exception for this controller: the advice applies (404 JSON).
	@Test
	void toggleLike_returns404_whenServiceThrowsNotFound() throws Exception {
		// Arrange
		doThrow(new NotFoundException("Comment not found.")).when(commentLikeService).toggleLike("alice001", 99L);

		// Act + Assert
		mockMvc.perform(post(BASE + "/comment/99").with(user("alice001")))
		       .andExpect(status().isNotFound())
		       .andExpect(jsonPath("$.message").value("Comment not found."));
	}

	// Viewer hand-off, anonymous row: null viewer, the count is the body.
	@Test
	void getLikeCount_passesNullViewer_whenAnonymous() throws Exception {
		// Arrange
		when(commentLikeService.getLikeCount(7L, null)).thenReturn(6L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/comment/7/like-count")).andExpect(status().isOk()).andExpect(jsonPath("$").value(6));
		verify(commentLikeService).getLikeCount(7L, null);
	}

	// Viewer hand-off, logged-in row. Catches a constant null viewer.
	@Test
	void getLikeCount_passesCallerAsViewer_whenAuthenticated() throws Exception {
		// Arrange
		when(commentLikeService.getLikeCount(7L, "alice001")).thenReturn(6L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/comment/7/like-count").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(6));
		verify(commentLikeService).getLikeCount(7L, "alice001");
	}

	// The body is the service's answer for the caller; both rows, so a constant
	// cannot pass.
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void isLiked_returnsServiceAnswerForCaller(boolean liked) throws Exception {
		// Arrange
		when(commentLikeService.isLikedByUser("alice001", 7L)).thenReturn(liked);

		// Act + Assert
		mockMvc.perform(get(BASE + "/comment/7/is-liked").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(content().string(String.valueOf(liked)));
	}
}
