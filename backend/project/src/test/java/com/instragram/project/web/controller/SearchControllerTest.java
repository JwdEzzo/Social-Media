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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.controller.SearchController;
import com.instragram.project.dto.post.response.GetPostResponse;
import com.instragram.project.dto.search.request.CreateSearchRequest;
import com.instragram.project.dto.search.response.GetSearchResponse;
import com.instragram.project.dto.user.request.SearchUserResponse;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.service.SearchService;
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

@WebMvcTest(SearchController.class)
class SearchControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/searches";

	@MockitoBean
	private SearchService searchService;

	private static Page<GetPostResponse> onePostPage() {
		GetPostResponse post = new GetPostResponse();
		post.setId(5L);
		post.setUsername("bobby123");
		post.setImageUrl("/api/instagram/posts/image/5");
		post.setDescription("Sunset at the beach");
		return new PageImpl<>(List.of(post), PageRequest.of(0, 10), 1);
	}

	// ------------------------------------------------------------ post search

	// Public post search, anonymous row: the term from ?q=, a null viewer (the
	// service hides private accounts' posts from it) and the @PageableDefault
	// (size 10, newest first). Post bytes are never inlined.
	@Test
	void searchPosts_passesTermNullViewerAndDefaultPageable_whenAnonymous() throws Exception {
		// Arrange
		when(searchService.getPostsByDescription(eq("sunset"), isNull(), any())).thenReturn(onePostPage());

		// Act
		mockMvc.perform(get(BASE + "/search-posts/containing").param("q", "sunset"))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].id").value(5))
		       .andExpect(jsonPath("$.content[0].description").value("Sunset at the beach"))
		       .andExpect(jsonPath("$.content[0].imageData").doesNotExist())
		       .andExpect(jsonPath("$.page.totalElements").value(1));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(searchService).getPostsByDescription(eq("sunset"), isNull(), pageable.capture());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.DESC, "createdAt"), pageable.getValue().getSort());
	}

	// Logged-in row: the caller is the viewer, so a follower finds a private
	// account's posts. Catches a constant null viewer.
	@Test
	void searchPosts_passesCallerAsViewer_whenAuthenticated() throws Exception {
		// Arrange
		when(searchService.getPostsByDescription(eq("sunset"), eq("alice001"), any())).thenReturn(Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/search-posts/containing").param("q", "sunset").with(user("alice001")))
		       .andExpect(status().isOk());
		verify(searchService).getPostsByDescription(eq("sunset"), eq("alice001"), any());
	}

	/*
	 * The term is a query parameter, not a path segment, so that it can carry
	 * the characters people type into a search box: a path cannot hold # or ?
	 * unencoded, and Spring's firewall rejects an encoded / or %. A term with
	 * all four reaches the service verbatim. Catches the term being moved back
	 * into the path (this request would 400 or 404) or trimmed/decoded twice.
	 */
	@Test
	void searchPosts_passesSpecialCharactersThroughVerbatim() throws Exception {
		// Arrange
		String term = "#sunset 100%/beach?";
		when(searchService.getPostsByDescription(eq(term), isNull(), any())).thenReturn(Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/search-posts/containing").param("q", term)).andExpect(status().isOk());
		verify(searchService).getPostsByDescription(eq(term), isNull(), any());
	}

	// ?q= is required: without it, a 400 naming the parameter, not a search for
	// null.
	@Test
	void searchPosts_returns400AndSkipsService_whenQMissing() throws Exception {
		// Act + Assert
		mockMvc.perform(get(BASE + "/search-posts/containing"))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.message").value("The required parameter 'q' is missing."));

		verifyNoInteractions(searchService);
	}

	// size=1000 is clamped to the configured max of 100.
	@Test
	void searchPosts_clampsPageSizeTo100() throws Exception {
		// Arrange
		when(searchService.getPostsByDescription(any(), any(), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/search-posts/containing").param("q", "sunset").param("size", "1000"))
		       .andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(searchService).getPostsByDescription(eq("sunset"), isNull(), pageable.capture());
		assertEquals(100, pageable.getValue().getPageSize());
	}

	// No @SortableBy: only the default field may be sorted on. Sorting the
	// public search by the author's email would leak its order; a 400 before the
	// service.
	@Test
	void searchPosts_returns400AndSkipsService_whenSortFieldNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get(BASE + "/search-posts/containing").param("q", "sunset").param("sort", "appUser.email"))
		       .andExpect(status().isBadRequest());

		verifyNoInteractions(searchService);
	}

	// ------------------------------------------------------------ user search

	// User search: the term and the @PageableDefault (size 10, by id) reach the
	// service. The response carries only the four public fields; no email or
	// password from the account.
	@Test
	void searchUsers_passesTermAndDefaultPageable() throws Exception {
		// Arrange
		SearchUserResponse bob = new SearchUserResponse(2L, "bobby123", "hi",
		      "/api/instagram/users/id/2/profile-image/preview");
		when(searchService.searchUsers(eq("bob"), any())).thenReturn(
		      new PageImpl<>(List.of(bob), PageRequest.of(0, 10), 1));

		// Act
		mockMvc.perform(get(BASE + "/search").param("q", "bob").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].id").value(2))
		       .andExpect(jsonPath("$.content[0].username").value("bobby123"))
		       .andExpect(jsonPath("$.content[0].bioText").value("hi"))
		       .andExpect(
		             jsonPath("$.content[0].profilePictureUrl").value("/api/instagram/users/id/2/profile-image/preview"))
		       .andExpect(jsonPath("$.content[0].email").doesNotExist())
		       .andExpect(jsonPath("$.content[0].password").doesNotExist())
		       .andExpect(jsonPath("$.page.totalElements").value(1));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(searchService).searchUsers(eq("bob"), pageable.capture());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.ASC, "id"), pageable.getValue().getSort());
	}

	// --------------------------------------------------------- recent searches

	// Saving a search: the body's term and the caller reach the service; 201 with
	// the saved row as the body (the frontend adds it to the list without a
	// refetch).
	@Test
	void createSearch_returns201WithSavedSearch() throws Exception {
		// Arrange
		GetSearchResponse saved = new GetSearchResponse();
		saved.setId(31L);
		saved.setSearchTerm("sunset");
		saved.setCreatedAt(LocalDateTime.of(2026, 7, 8, 9, 10));
		when(searchService.createSearch(any(), eq("alice001"))).thenReturn(saved);

		// Act
		mockMvc.perform(post(BASE + "/recent").contentType(MediaType.APPLICATION_JSON).content("""
		      {"searchTerm": "sunset"}
		      """).with(user("alice001")))
		       .andExpect(status().isCreated())
		       .andExpect(jsonPath("$.id").value(31))
		       .andExpect(jsonPath("$.searchTerm").value("sunset"))
		       .andExpect(jsonPath("$.createdAt").value("2026-07-08T09:10:00"));

		// Assert
		ArgumentCaptor<CreateSearchRequest> sent = ArgumentCaptor.forClass(CreateSearchRequest.class);
		verify(searchService).createSearch(sent.capture(), eq("alice001"));
		assertEquals("sunset", sent.getValue().getSearchTerm());
	}

	// @Valid wiring: a blank term is a 400 keyed by field, before the service.
	@Test
	void createSearch_returns400AndSkipsService_whenTermBlank() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/recent").contentType(MediaType.APPLICATION_JSON).content("""
		      {"searchTerm": " "}
		      """).with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.searchTerm[0]").value("Search term is required."));

		verifyNoInteractions(searchService);
	}

	// The caller's own recents, newest first by default.
	@Test
	void getSearches_passesCallerAndDefaultPageable() throws Exception {
		// Arrange
		when(searchService.getSearchesForUser(eq("alice001"), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/recent").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.page.totalElements").value(0));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(searchService).getSearchesForUser(eq("alice001"), pageable.capture());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.DESC, "createdAt"), pageable.getValue().getSort());
	}

	// Removing one recent: caller and id to the service (it only deletes the
	// caller's own row); 204.
	@Test
	void deleteSearch_returns204AndPassesCallerAndId() throws Exception {
		// Act + Assert
		mockMvc.perform(delete(BASE + "/recent/31").with(user("alice001")))
		       .andExpect(status().isNoContent())
		       .andExpect(content().string(""));

		verify(searchService).deleteSearchForUser("alice001", 31L);
	}

	// One service exception for this controller: the advice applies (404 JSON
	// for someone else's or an unknown search).
	@Test
	void deleteSearch_returns404_whenServiceThrowsNotFound() throws Exception {
		// Arrange
		doThrow(new NotFoundException("Search not found.")).when(searchService).deleteSearchForUser("alice001", 99L);

		// Act + Assert
		mockMvc.perform(delete(BASE + "/recent/99").with(user("alice001")))
		       .andExpect(status().isNotFound())
		       .andExpect(jsonPath("$.message").value("Search not found."));
	}

	// Clearing all recents: the same path as the list, DELETE verb, for the
	// caller only; 204. Catches the two DELETE mappings being confused.
	@Test
	void deleteAllSearches_returns204ForCaller() throws Exception {
		// Act + Assert
		mockMvc.perform(delete(BASE + "/recent").with(user("alice001"))).andExpect(status().isNoContent());

		verify(searchService).deleteAllSearchesForUser("alice001");
	}
}
