package com.instragram.project.web.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.controller.FollowRequestController;
import com.instragram.project.dto.follow.response.FollowRequestResponse;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.service.FollowService;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Every endpoint here is the caller's own inbox or outbox, so the caller's name
 * is the only identity the service gets. None is a public GET, so there is no
 * anonymous row: the security chain answers those (see
 * {@code SecurityAccessTest}).
 */
@WebMvcTest(FollowRequestController.class)
class FollowRequestControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/follow-requests";

	@MockitoBean
	private FollowService followService;

	private static Page<FollowRequestResponse> oneRequestPage() {
		FollowRequestResponse request = new FollowRequestResponse(42L, "bobby123",
		      "/api/instagram/users/id/2/profile-image/preview", "alice001",
		      "/api/instagram/users/id/1/profile-image/preview", "PENDING", LocalDateTime.of(2026, 5, 6, 7, 8));
		return new PageImpl<>(List.of(request), PageRequest.of(0, 10), 1);
	}

	// ------------------------------------------------------------------- lists

	// Incoming list: the caller is the target, the @PageableDefault is size 10,
	// newest first, and the PagedModel carries the request fields the
	// notification list renders.
	@Test
	void getIncoming_passesCallerAndDefaultPageable() throws Exception {
		// Arrange
		when(followService.getAllPendingIncomingRequests(eq("alice001"), any())).thenReturn(oneRequestPage());

		// Act
		mockMvc.perform(get(BASE + "/incoming").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].requestId").value(42))
		       .andExpect(jsonPath("$.content[0].requesterUsername").value("bobby123"))
		       .andExpect(jsonPath("$.content[0].targetUsername").value("alice001"))
		       .andExpect(jsonPath("$.content[0].status").value("PENDING"))
		       .andExpect(jsonPath("$.content[0].createdAt").value("2026-05-06T07:08:00"))
		       .andExpect(jsonPath("$.page.totalElements").value(1));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(followService).getAllPendingIncomingRequests(eq("alice001"), pageable.capture());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.DESC, "createdAt"), pageable.getValue().getSort());
	}

	// Outgoing list: the caller is the requester, and the client's paging is
	// passed through. Catches the two lists being wired to the same service
	// method (the caller would see requests to them as requests they sent).
	@Test
	void getOutgoing_passesCallerAndClientPageable() throws Exception {
		// Arrange
		when(followService.getAllOutgoingRequests(eq("alice001"), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/outgoing").param("page", "1")
		                                       .param("size", "5")
		                                       .param("sort", "createdAt,asc")
		                                       .with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.page.totalElements").value(0));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(followService).getAllOutgoingRequests(eq("alice001"), pageable.capture());
		assertEquals(1, pageable.getValue().getPageNumber());
		assertEquals(5, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.ASC, "createdAt"), pageable.getValue().getSort());
	}

	// size=1000 is clamped to the configured max of 100.
	@Test
	void getIncoming_clampsPageSizeTo100() throws Exception {
		// Arrange
		when(followService.getAllPendingIncomingRequests(any(), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/incoming").param("size", "1000").with(user("alice001")))
		       .andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(followService).getAllPendingIncomingRequests(eq("alice001"), pageable.capture());
		assertEquals(100, pageable.getValue().getPageSize());
	}

	// No @SortableBy: only createdAt is allowed, anything else is a 400 before the
	// service.
	@Test
	void getIncoming_returns400AndSkipsService_whenSortFieldNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get(BASE + "/incoming").param("sort", "requester.email").with(user("alice001")))
		       .andExpect(status().isBadRequest());

		verifyNoInteractions(followService);
	}

	// ------------------------------------------------------------------ counts

	// The two badge counts call different service methods for the caller.
	@Test
	void counts_returnServiceNumbersForCaller() throws Exception {
		// Arrange
		when(followService.getFollowRequestsCount("alice001")).thenReturn(3L);
		when(followService.getOutgoingRequestsCount("alice001")).thenReturn(1L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/incoming/count").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(3));
		mockMvc.perform(get(BASE + "/outgoing/count").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(1));
	}

	// ----------------------------------------------------------- respond / cancel

	/*
	 * Accept and decline share one service method and differ only in the
	 * boolean the controller hard-codes. A copy-paste slip (decline passing
	 * true) would silently let a declined requester in to a private account.
	 * The caller is passed as the target: the service checks the request was
	 * addressed to them.
	 */
	@Test
	void accept_returns204AndRespondsWithTrue() throws Exception {
		// Act + Assert
		mockMvc.perform(put(BASE + "/accept/42").with(user("alice001")))
		       .andExpect(status().isNoContent())
		       .andExpect(content().string(""));

		verify(followService).respondToFollowRequest(42L, "alice001", true);
	}

	// Decline row of the above: false.
	@Test
	void decline_returns204AndRespondsWithFalse() throws Exception {
		// Act + Assert
		mockMvc.perform(put(BASE + "/decline/42").with(user("alice001"))).andExpect(status().isNoContent());

		verify(followService).respondToFollowRequest(42L, "alice001", false);
	}

	// One service exception for this controller: the advice applies (403 JSON
	// when the request was addressed to someone else).
	@Test
	void accept_returns403_whenServiceThrowsForbidden() throws Exception {
		// Arrange
		doThrow(new ForbiddenException("This request is not addressed to you.")).when(followService)
		                                                                        .respondToFollowRequest(42L,
		                                                                              "mallory9", true);

		// Act + Assert
		mockMvc.perform(put(BASE + "/accept/42").with(user("mallory9")))
		       .andExpect(status().isForbidden())
		       .andExpect(jsonPath("$.message").value("This request is not addressed to you."));
	}

	// The requester withdraws their own request: id and caller to the service; 204.
	@Test
	void cancel_returns204AndPassesIdAndCaller() throws Exception {
		// Act + Assert
		mockMvc.perform(delete(BASE + "/cancel/42").with(user("bobby123"))).andExpect(status().isNoContent());

		verify(followService).cancelFollowRequest(42L, "bobby123");
	}
}
