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

import com.instragram.project.controller.PostLikeController;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.service.PostLikeService;
import com.instragram.project.web.WebLayerTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The four toggle controllers share one shape: a 204 toggle, a public count with
 * the viewer hand-off, and a "did I?" boolean. None takes a body or a Pageable,
 * so there are no @Valid or paging cases.
 */
@WebMvcTest(PostLikeController.class)
class PostLikeControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/post-likes";

	@MockitoBean
	private PostLikeService postLikeService;

	/*
	 * The liker is the caller and the post the path; nothing in the request could
	 * name someone else. Catches ok() in place of noContent() and a name taken
	 * from anywhere but the security context.
	 */
	@Test
	void toggleLike_returns204AndPassesCallerAndPostId() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/post/5").with(user("alice001")))
		      .andExpect(status().isNoContent())
		      .andExpect(content().string(""));

		verify(postLikeService).toggleLike("alice001", 5L);
	}

	// One service exception for this controller: the advice applies (404 JSON).
	@Test
	void toggleLike_returns404_whenServiceThrowsNotFound() throws Exception {
		// Arrange
		doThrow(new NotFoundException("Post not found.")).when(postLikeService).toggleLike("alice001", 99L);

		// Act + Assert
		mockMvc.perform(post(BASE + "/post/99").with(user("alice001")))
		      .andExpect(status().isNotFound())
		      .andExpect(jsonPath("$.message").value("Post not found."));
	}

	// Viewer hand-off, anonymous row: the public count passes a null viewer, which
	// the service's privacy check reads as "logged out".
	@Test
	void getLikeCount_passesNullViewer_whenAnonymous() throws Exception {
		// Arrange
		when(postLikeService.getLikeCount(5L, null)).thenReturn(8L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5/like-count")).andExpect(status().isOk()).andExpect(jsonPath("$").value(8));
		verify(postLikeService).getLikeCount(5L, null);
	}

	// Viewer hand-off, logged-in row. Catches a constant null viewer (a follower
	// of a private account would see no likes).
	@Test
	void getLikeCount_passesCallerAsViewer_whenAuthenticated() throws Exception {
		// Arrange
		when(postLikeService.getLikeCount(5L, "alice001")).thenReturn(8L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5/like-count").with(user("alice001")))
		      .andExpect(status().isOk())
		      .andExpect(jsonPath("$").value(8));
		verify(postLikeService).getLikeCount(5L, "alice001");
	}

	// The body is the service's answer for the caller, as a bare JSON boolean.
	// Both rows, so a hard-coded true or false cannot pass.
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void isLiked_returnsServiceAnswerForCaller(boolean liked) throws Exception {
		// Arrange
		when(postLikeService.isLikedByUser("alice001", 5L)).thenReturn(liked);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5/is-liked").with(user("alice001")))
		      .andExpect(status().isOk())
		      .andExpect(content().string(String.valueOf(liked)));
	}
}
