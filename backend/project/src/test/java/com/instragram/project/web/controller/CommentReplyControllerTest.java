package com.instragram.project.web.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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

import com.instragram.project.controller.CommentReplyController;
import com.instragram.project.dto.reply.request.EditReplyRequest;
import com.instragram.project.dto.reply.request.WriteReplyRequest;
import com.instragram.project.dto.reply.response.GetReplyResponse;
import com.instragram.project.dto.user.response.GetUserResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.service.CommentReplyService;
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

@WebMvcTest(CommentReplyController.class)
class CommentReplyControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/comment-replies";

	@MockitoBean
	private CommentReplyService commentReplyService;

	private static GetReplyResponse reply() {
		GetUserResponse author = new GetUserResponse(2L, "bobby123", "hi",
		      "/api/instagram/users/id/2/profile-image/preview", AccountStatus.PUBLIC, LocalDateTime.of(2026, 1, 2, 3, 4),
		      null);
		return new GetReplyResponse(11L, "Thanks!", LocalDateTime.of(2026, 3, 4, 5, 6), author);
	}

	// ------------------------------------------------------------------ create

	// Body fields and the caller's name reach the service; 201 with no body.
	@Test
	void createReply_returns201AndPassesBodyAndCaller() throws Exception {
		// Act
		mockMvc.perform(post(BASE + "/create-reply").contentType(MediaType.APPLICATION_JSON).content("""
		      {"content": "Thanks!", "commentId": 7}
		      """).with(user("alice001"))).andExpect(status().isCreated()).andExpect(content().string(""));

		// Assert
		ArgumentCaptor<WriteReplyRequest> sent = ArgumentCaptor.forClass(WriteReplyRequest.class);
		verify(commentReplyService).createCommentReply(sent.capture(), eq("alice001"));
		assertEquals("Thanks!", sent.getValue().getContent());
		assertEquals(7L, sent.getValue().getCommentId());
	}

	// @Valid wiring: a reply without its comment id is a 400 keyed by field,
	// before the service (which would otherwise look up a null id).
	@Test
	void createReply_returns400AndSkipsService_whenCommentIdMissing() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/create-reply").contentType(MediaType.APPLICATION_JSON).content("""
		      {"content": "Thanks!"}
		      """).with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.commentId[0]").value("Comment ID is required"));

		verifyNoInteractions(commentReplyService);
	}

	// --------------------------------------------------------------- reply count

	// Viewer hand-off, anonymous row: null viewer, the count is the body.
	@Test
	void getReplyCount_passesNullViewer_whenAnonymous() throws Exception {
		// Arrange
		when(commentReplyService.getReplyCount(7L, null)).thenReturn(4L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/comment/7/reply-count"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(4));
		verify(commentReplyService).getReplyCount(7L, null);
	}

	// Viewer hand-off, logged-in row. Catches a constant null viewer (a follower
	// of a private account would see no replies).
	@Test
	void getReplyCount_passesCallerAsViewer_whenAuthenticated() throws Exception {
		// Arrange
		when(commentReplyService.getReplyCount(7L, "alice001")).thenReturn(4L);

		// Act + Assert
		mockMvc.perform(get(BASE + "/comment/7/reply-count").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(4));
		verify(commentReplyService).getReplyCount(7L, "alice001");
	}

	// One service exception for this controller: the advice applies (404 JSON).
	// Unlike CommentController's count, there is no existence check here; the
	// 404 for an unknown comment comes from the service.
	@Test
	void getReplyCount_returns404_whenServiceThrowsNotFound() throws Exception {
		// Arrange
		when(commentReplyService.getReplyCount(99L, null)).thenThrow(new NotFoundException("Comment not found."));

		// Act + Assert
		mockMvc.perform(get(BASE + "/comment/99/reply-count"))
		       .andExpect(status().isNotFound())
		       .andExpect(jsonPath("$.message").value("Comment not found."));
	}

	// -------------------------------------------------------------- reply list

	// Anonymous row of the list: null viewer, the @PageableDefault (size 10,
	// newest first) and the response shape. The author is a GetUserResponse:
	// asserting password/email/tokenVersion absent catches the DTO ever being
	// swapped for the AppUser entity.
	@Test
	void getReplies_passesNullViewerAndDefaultPageable_whenAnonymous() throws Exception {
		// Arrange
		when(commentReplyService.findByCommentId(eq(7L), isNull(), any())).thenReturn(
		      new PageImpl<>(List.of(reply()), PageRequest.of(0, 10), 1));

		// Act
		mockMvc.perform(get(BASE + "/comment/7"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].id").value(11))
		       .andExpect(jsonPath("$.content[0].content").value("Thanks!"))
		       .andExpect(jsonPath("$.content[0].createdAt").value("2026-03-04T05:06:00"))
		       .andExpect(jsonPath("$.content[0].appUser.username").value("bobby123"))
		       .andExpect(jsonPath("$.content[0].appUser.password").doesNotExist())
		       .andExpect(jsonPath("$.content[0].appUser.email").doesNotExist())
		       .andExpect(jsonPath("$.content[0].appUser.tokenVersion").doesNotExist())
		       .andExpect(jsonPath("$.page.totalElements").value(1));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(commentReplyService).findByCommentId(eq(7L), isNull(), pageable.capture());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.DESC, "createdAt"), pageable.getValue().getSort());
	}

	// Logged-in row, with the client's paging passed through.
	@Test
	void getReplies_passesCallerAndClientPageable_whenAuthenticated() throws Exception {
		// Arrange
		when(commentReplyService.findByCommentId(eq(7L), eq("alice001"), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/comment/7").param("page", "1")
		                                        .param("size", "5")
		                                        .param("sort", "createdAt,asc")
		                                        .with(user("alice001")))
		       .andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(commentReplyService).findByCommentId(eq(7L), eq("alice001"), pageable.capture());
		assertEquals(1, pageable.getValue().getPageNumber());
		assertEquals(5, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.ASC, "createdAt"), pageable.getValue().getSort());
	}

	// size=1000 is clamped to the configured max of 100.
	@Test
	void getReplies_clampsPageSizeTo100() throws Exception {
		// Arrange
		when(commentReplyService.findByCommentId(any(), any(), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/comment/7").param("size", "1000")).andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(commentReplyService).findByCommentId(eq(7L), isNull(), pageable.capture());
		assertEquals(100, pageable.getValue().getPageSize());
	}

	// No @SortableBy: only createdAt is allowed, anything else is a 400 before the
	// service.
	@Test
	void getReplies_returns400AndSkipsService_whenSortFieldNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get(BASE + "/comment/7").param("sort", "appUser.email")).andExpect(status().isBadRequest());

		verifyNoInteractions(commentReplyService);
	}

	// -------------------------------------------------------------------- edit

	// Path id, body and caller reach the service; 200 with an empty body (as in
	// CommentController's edit).
	@Test
	void editReply_returns200AndPassesIdBodyAndCaller() throws Exception {
		// Act
		mockMvc.perform(put(BASE + "/edit-reply/11").contentType(MediaType.APPLICATION_JSON).content("""
		      {"content": "Edited"}
		      """).with(user("alice001"))).andExpect(status().isOk()).andExpect(content().string(""));

		// Assert
		ArgumentCaptor<EditReplyRequest> sent = ArgumentCaptor.forClass(EditReplyRequest.class);
		verify(commentReplyService).editCommentReply(eq(11L), sent.capture(), eq("alice001"));
		assertEquals("Edited", sent.getValue().getContent());
	}

	// @Valid wiring on the edit body: a blank reply is a 400, before the service.
	@Test
	void editReply_returns400AndSkipsService_whenContentBlank() throws Exception {
		// Act + Assert
		mockMvc.perform(put(BASE + "/edit-reply/11").contentType(MediaType.APPLICATION_JSON).content("""
		      {"content": ""}
		      """).with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.content[0]").value("Reply content is required"));

		verifyNoInteractions(commentReplyService);
	}

	// ------------------------------------------------------------------ delete

	// Path id and caller reach the service (it decides who may delete); 204.
	@Test
	void deleteReply_returns204AndPassesIdAndCaller() throws Exception {
		// Act + Assert
		mockMvc.perform(delete(BASE + "/delete-reply/11").with(user("alice001"))).andExpect(status().isNoContent());

		verify(commentReplyService).deleteCommentReplyByPostOrCommentOrReplyOwner(11L, "alice001");
	}
}
