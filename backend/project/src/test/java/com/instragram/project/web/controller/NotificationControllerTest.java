package com.instragram.project.web.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.controller.NotificationController;
import com.instragram.project.dto.notification.NotificationResponse;
import com.instragram.project.dto.user.response.GetUserResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.service.AppUserService;
import com.instragram.project.service.NotificationService;
import com.instragram.project.web.WebLayerTestBase;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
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
 * The controller resolves the caller's username to an id once per request
 * ({@code appUserService.getUserByUsername(name).getId()}) and passes that id to
 * the service, as the recipient and as the requesting user. The caller here is
 * alice001 with id 1; notification ids are kept different (77) so a swapped
 * pair of Long arguments shows up in the verify.
 */
@WebMvcTest(NotificationController.class)
class NotificationControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/notifications";

	@MockitoBean
	private NotificationService notificationService;

	@MockitoBean
	private AppUserService appUserService;

	@BeforeEach
	void callerIsAliceWithId1() {
		GetUserResponse alice = new GetUserResponse(1L, "alice001", null, null, AccountStatus.PUBLIC, null, null);
		when(appUserService.getUserByUsername("alice001")).thenReturn(alice);
	}

	private static NotificationResponse unreadLike() {
		GetUserResponse sender = new GetUserResponse(2L, "bobby123", "hi",
		      "/api/instagram/users/id/2/profile-image/preview", AccountStatus.PUBLIC, LocalDateTime.of(2026, 1, 2, 3, 4),
		      null);
		return new NotificationResponse(77L, sender, "POST_LIKE", 5L, false, LocalDateTime.of(2026, 6, 7, 8, 9));
	}

	// ------------------------------------------------------------------- lists

	/*
	 * The full list: the caller's id (not their name) is passed as both
	 * recipient and requester, with the @PageableDefault (size 10, newest
	 * first). The response is checked key by key against what the frontend
	 * reads (types/response-types.ts); the read flag has its own test below
	 * (B50). The sender is a GetUserResponse, so its email, password and
	 * tokenVersion must not appear.
	 */
	@Test
	void getNotifications_passesCallerIdTwiceAndDefaultPageable() throws Exception {
		// Arrange
		when(notificationService.getNotificationsForUser(eq(1L), eq(1L), any())).thenReturn(
		      new PageImpl<>(List.of(unreadLike()), PageRequest.of(0, 10), 1));

		// Act
		mockMvc.perform(get(BASE).with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].id").value(77))
		       .andExpect(jsonPath("$.content[0].sender.username").value("bobby123"))
		       .andExpect(jsonPath("$.content[0].notificationType").value("POST_LIKE"))
		       .andExpect(jsonPath("$.content[0].entityId").value(5))
		       .andExpect(jsonPath("$.content[0].createdAt").value("2026-06-07T08:09:00"))
		       .andExpect(jsonPath("$.content[0].sender.email").doesNotExist())
		       .andExpect(jsonPath("$.content[0].sender.password").doesNotExist())
		       .andExpect(jsonPath("$.content[0].sender.tokenVersion").doesNotExist())
		       .andExpect(jsonPath("$.page.totalElements").value(1));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(notificationService).getNotificationsForUser(eq(1L), eq(1L), pageable.capture());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.DESC, "createdAt"), pageable.getValue().getSort());
	}

	// size=1000 is clamped to the configured max of 100.
	@Test
	void getNotifications_clampsPageSizeTo100() throws Exception {
		// Arrange
		when(notificationService.getNotificationsForUser(any(), any(), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE).param("size", "1000").with(user("alice001"))).andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(notificationService).getNotificationsForUser(eq(1L), eq(1L), pageable.capture());
		assertEquals(100, pageable.getValue().getPageSize());
	}

	// Client paging passes through.
	@Test
	void getNotifications_passesClientPageable() throws Exception {
		// Arrange
		when(notificationService.getNotificationsForUser(any(), any(), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE).param("page", "3").param("size", "20").with(user("alice001")))
		       .andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(notificationService).getNotificationsForUser(eq(1L), eq(1L), pageable.capture());
		assertEquals(3, pageable.getValue().getPageNumber());
		assertEquals(20, pageable.getValue().getPageSize());
	}

	// No @SortableBy: only createdAt is allowed, anything else is a 400 before the
	// caller is even resolved.
	@Test
	void getNotifications_returns400AndSkipsServices_whenSortFieldNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get(BASE).param("sort", "sender.email").with(user("alice001")))
		       .andExpect(status().isBadRequest());

		verifyNoInteractions(notificationService, appUserService);
	}

	// The bell dropdown: a plain JSON array (not a PagedModel), for the caller's
	// id.
	@Test
	void getLatest3_returnsArrayForCallerId() throws Exception {
		// Arrange
		when(notificationService.getLatest3Notifications(1L, 1L)).thenReturn(List.of(unreadLike()));

		// Act + Assert
		mockMvc.perform(get(BASE + "/latest-3").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$[0].id").value(77))
		       .andExpect(jsonPath("$[0].notificationType").value("POST_LIKE"));
	}

	/*
	 * The read flag must reach the client under the key the frontend reads:
	 * isRead (types/response-types.ts; the dropdown and the notification page
	 * highlight entries with !notification.isRead). Lombok's getter for a
	 * boolean field named isRead is isRead(), from which Jackson derives the
	 * property "read", so today the JSON has "read" and no "isRead", and every
	 * notification looks unread on the frontend. Asserting "read" absent as
	 * well catches a fix that adds the right key but leaves the old one.
	 */
	@Disabled("B50: NotificationResponse serialises isRead as \"read\"; the frontend reads isRead")
	@Test
	void notifications_serialiseReadFlagAsIsRead() throws Exception {
		// Arrange
		when(notificationService.getLatest3Notifications(1L, 1L)).thenReturn(List.of(unreadLike()));

		// Act + Assert
		mockMvc.perform(get(BASE + "/latest-3").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$[0].isRead").value(false))
		       .andExpect(jsonPath("$[0].read").doesNotExist());
	}

	// The badge number for the caller's id is the body.
	@Test
	void getUnreadCount_returnsCountForCallerId() throws Exception {
		// Arrange
		when(notificationService.getUnreadCount(1L, 1L)).thenReturn(4L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/unread-count").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(4));
	}

	// ---------------------------------------------------------------- mark read

	/*
	 * markAsRead takes (notificationId, requestingUserId), two Longs. Swapped,
	 * it would mark notification 1 as read on behalf of user 77, and the
	 * service's ownership check would compare the wrong ids. The distinct values
	 * (77 and 1) make the order observable. 204 with no body.
	 */
	@Test
	void markAsRead_returns204AndPassesNotificationIdThenCallerId() throws Exception {
		// Act + Assert
		mockMvc.perform(put(BASE + "/mark-as-read/77").with(user("alice001")))
		       .andExpect(status().isNoContent())
		       .andExpect(content().string(""));

		verify(notificationService).markAsRead(77L, 1L);
	}

	// Mark all: the caller's id as recipient and requester; 204.
	@Test
	void markAllAsRead_returns204ForCallerId() throws Exception {
		// Act + Assert
		mockMvc.perform(put(BASE + "/mark-all-as-read").with(user("alice001"))).andExpect(status().isNoContent());

		verify(notificationService).markAllAsRead(1L, 1L);
	}

	// One service exception for this controller: a caller whose row is gone
	// (deleted between token issue and request) is a 404 from the id lookup, and
	// the notification service is never reached.
	@Test
	void unreadCount_returns404AndSkipsNotificationService_whenCallerRowIsGone() throws Exception {
		// Arrange
		when(appUserService.getUserByUsername("ghost99")).thenThrow(new NotFoundException("User not found."));

		// Act + Assert
		mockMvc.perform(get(BASE + "/unread-count").with(user("ghost99")))
		       .andExpect(status().isNotFound())
		       .andExpect(jsonPath("$.message").value("User not found."));

		verifyNoInteractions(notificationService);
	}
}
