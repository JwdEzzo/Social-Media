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

import com.instragram.project.controller.FollowController;
import com.instragram.project.exception.BadRequestException;
import com.instragram.project.service.FollowService;
import com.instragram.project.web.WebLayerTestBase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@WebMvcTest(FollowController.class)
class FollowControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/follows";

	@MockitoBean
	private FollowService followService;

	/*
	 * The follower is the caller and the account to follow is the path. Both are
	 * Strings, so swapping them compiles and would make bobby123 follow
	 * alice001 (or send bobby123 a request on alice001's behalf). The exact
	 * verify is what catches that. 204 with no body.
	 */
	@Test
	void toggleFollow_returns204AndPassesCallerAsFollowerAndPathAsTarget() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/following/bobby123").with(user("alice001")))
		       .andExpect(status().isNoContent())
		       .andExpect(content().string(""));

		verify(followService).toggleFollow("alice001", "bobby123");
	}

	// One service exception for this controller: the advice applies (following
	// yourself is a 400 JSON).
	@Test
	void toggleFollow_returns400_whenServiceThrowsBadRequest() throws Exception {
		// Arrange
		doThrow(new BadRequestException("You cannot follow yourself.")).when(followService)
		                                                               .toggleFollow("alice001", "alice001");

		// Act + Assert
		mockMvc.perform(post(BASE + "/following/alice001").with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.message").value("You cannot follow yourself."));
	}

	// Public counts: no Authentication parameter, so no viewer hand-off. The path
	// username reaches the service and the number is the body; anonymous, as a
	// logged-out profile page calls them.
	@Test
	void getFollowerCount_returnsCountForPathUser() throws Exception {
		// Arrange
		when(followService.getFollowersCount("bobby123")).thenReturn(120L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/user/bobby123/follower-count"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(120));
	}

	// The two count routes call different service methods. Catches them being
	// wired to the same one (a profile would show equal follower and following
	// numbers).
	@Test
	void getFollowingCount_returnsCountForPathUser() throws Exception {
		// Arrange
		when(followService.getFollowingCount("bobby123")).thenReturn(45L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/user/bobby123/following-count"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(45));
	}

	// Same order as the toggle: (caller, path). The bare boolean is the service's
	// answer; both rows, so a constant cannot pass.
	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void alreadyFollows_returnsServiceAnswer_forCallerAndPathUser(boolean follows) throws Exception {
		// Arrange
		when(followService.isFollowed("alice001", "bobby123")).thenReturn(follows);

		// Act + Assert
		mockMvc.perform(get(BASE + "/already-follows/bobby123").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(content().string(String.valueOf(follows)));
	}

	// A pending request's id is passed through; (caller, path) is the requester
	// and target.
	@Test
	void pendingRequest_returnsRequestId_whenOneIsPending() throws Exception {
		// Arrange
		when(followService.getPendingRequestId("alice001", "bobby123")).thenReturn(42L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/pending-request/bobby123").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(content().string("42"));
	}

	/*
	 * Controller-only logic: the service answers null when nothing is pending,
	 * and the controller turns that into 0 so the frontend always gets a number
	 * ("0 means no request"). Without the fallback the body would be empty, and
	 * the client's JSON parse of the response would fail.
	 */
	@Test
	void pendingRequest_returnsZero_whenNoneIsPending() throws Exception {
		// Arrange
		when(followService.getPendingRequestId("alice001", "bobby123")).thenReturn(null);

		// Act + Assert
		mockMvc.perform(get(BASE + "/pending-request/bobby123").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(content().string("0"));
	}
}
