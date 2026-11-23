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

import com.instragram.project.controller.PostSaveController;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.service.PostSaveService;
import com.instragram.project.web.WebLayerTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Same shape as {@link PostLikeControllerTest}; see its Javadoc. */
@WebMvcTest(PostSaveController.class)
class PostSaveControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/post-saves";

	@MockitoBean
	private PostSaveService postSaveService;

	// The saver is the caller, the post comes from the path; 204 with no body.
	@Test
	void toggleSave_returns204AndPassesCallerAndPostId() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/post/5").with(user("alice001")))
		       .andExpect(status().isNoContent())
		       .andExpect(content().string(""));

		verify(postSaveService).toggleSave("alice001", 5L);
	}

	// One service exception for this controller: the advice applies (404 JSON).
	@Test
	void toggleSave_returns404_whenServiceThrowsNotFound() throws Exception {
		// Arrange
		doThrow(new NotFoundException("Post not found.")).when(postSaveService).toggleSave("alice001", 99L);

		// Act + Assert
		mockMvc.perform(post(BASE + "/post/99").with(user("alice001")))
		       .andExpect(status().isNotFound())
		       .andExpect(jsonPath("$.message").value("Post not found."));
	}

	// Viewer hand-off, anonymous row: null viewer, the count is the body.
	@Test
	void getSaveCount_passesNullViewer_whenAnonymous() throws Exception {
		// Arrange
		when(postSaveService.getSaveCount(5L, null)).thenReturn(2L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5/save-count")).andExpect(status().isOk()).andExpect(jsonPath("$").value(2));
		verify(postSaveService).getSaveCount(5L, null);
	}

	// Viewer hand-off, logged-in row. Catches a constant null viewer.
	@Test
	void getSaveCount_passesCallerAsViewer_whenAuthenticated() throws Exception {
		// Arrange
		when(postSaveService.getSaveCount(5L, "alice001")).thenReturn(2L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5/save-count").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(2));
		verify(postSaveService).getSaveCount(5L, "alice001");
	}

	// The body is the service's answer for the caller; both rows, so a constant
	// cannot pass.
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void isSaved_returnsServiceAnswerForCaller(boolean saved) throws Exception {
		// Arrange
		when(postSaveService.isSavedByUser("alice001", 5L)).thenReturn(saved);

		// Act + Assert
		mockMvc.perform(get(BASE + "/post/5/is-saved").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(content().string(String.valueOf(saved)));
	}
}
