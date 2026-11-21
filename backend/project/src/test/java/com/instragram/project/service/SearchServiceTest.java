package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.post.response.GetPostResponse;
import com.instragram.project.dto.search.request.CreateSearchRequest;
import com.instragram.project.dto.search.response.GetSearchResponse;
import com.instragram.project.dto.user.request.SearchUserResponse;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.RecentSearch;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.repository.SearchRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/**
 * MappingMethods is mocked here; its converters are tested in
 * {@code MappingMethodsTest}, and the 150-character / not-blank rules on the
 * search term in {@code CreateSearchRequestValidationTest}.
 * <p>
 * The search queries themselves (substring match, the privacy filter on post
 * search, the upsert and trim statements) are SQL and not unit-testable; these
 * tests pin what the service passes to them and in what order.
 * <p>
 * Paged tests use page size 1 with total 5: a full page, so PageImpl keeps the
 * 5, and a service that rebuilt the page from its content would report 1.
 */
@ExtendWith(MockitoExtension.class)
class SearchServiceTest {

	@Mock
	AppUserRepository appUserRepository;
	@Mock
	PostRepository postRepository;
	@Mock
	MappingMethods mappingMethods;
	@Mock
	SearchRepository searchRepository;

	@InjectMocks
	SearchService searchService;

	private static final PageRequest ONE_PER_PAGE = PageRequest.of(0, 1);

	private AppUser bob;

	@BeforeEach
	void setUp() {
		bob = new AppUser();
		bob.setId(2L);
		bob.setUsername("bob");
	}

	private static CreateSearchRequest request(String term) {
		CreateSearchRequest request = new CreateSearchRequest();
		request.setSearchTerm(term);
		return request;
	}

	// ---------------------------------------------------------------- search users

	@Test
	void searchUsers_returnsMappedPage() {
		// Arrange
		AppUser match = new AppUser();
		SearchUserResponse response = new SearchUserResponse();
		Page<AppUser> page = new PageImpl<>(List.of(match), ONE_PER_PAGE, 5);
		when(appUserRepository.findByUsernameContaining("jo", ONE_PER_PAGE)).thenReturn(page);
		when(mappingMethods.convertAppUserEntityToSearchUserResponse(match)).thenReturn(response);

		// Act
		Page<SearchUserResponse> result = searchService.searchUsers("jo", ONE_PER_PAGE);

		// Assert
		assertSame(response, result.getContent().get(0));
		assertEquals(5, result.getTotalElements());
	}

	// ---------------------------------------------------------------- search posts

	// The privacy filter lives in the query, so the viewer's name must reach
	// it; the exact-argument stub fails if it's dropped or swapped with the text.
	@Test
	void getPostsByDescription_passesViewerToQuery_andMapsPage() {
		// Arrange
		Post match = new Post();
		match.setId(10L);
		GetPostResponse response = new GetPostResponse();
		Page<Post> page = new PageImpl<>(List.of(match), ONE_PER_PAGE, 5);
		when(postRepository.findByDescriptionContaining("sunset", "bob", ONE_PER_PAGE)).thenReturn(page);
		when(mappingMethods.convertPostEntityToGetPostResponse(match)).thenReturn(response);

		// Act
		Page<GetPostResponse> result = searchService.getPostsByDescription("sunset", "bob", ONE_PER_PAGE);

		// Assert
		assertSame(response, result.getContent().get(0));
		assertEquals(5, result.getTotalElements());
	}

	// ---------------------------------------------------------------- create

	/**
	 * Three things in one flow. The term is trimmed, so " cats " and "cats" are
	 * one recent search, not two (the stubs and verifies all use "cats"). The
	 * upsert runs before the trim to 20, or adding a 21st term would leave 21
	 * rows. And the response is built from the row read back after both
	 * statements, the one that carries the id and timestamp.
	 */
	@Test
	void createSearch_upsertsTrimmedTermThenCapsAt20_andReturnsStoredRow() {
		// Arrange
		RecentSearch stored = new RecentSearch();
		GetSearchResponse response = new GetSearchResponse();
		// Called twice: once at the start, once again by the read-back helper.
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(searchRepository.findByAppUserAndSearchTerm(bob, "cats")).thenReturn(Optional.of(stored));
		when(mappingMethods.mapRecentSearchToGetSearchResponse(stored)).thenReturn(response);

		// Act
		GetSearchResponse result = searchService.createSearch(request("  cats  "), "bob");

		// Assert
		assertSame(response, result);
		InOrder order = inOrder(searchRepository);
		order.verify(searchRepository).upsert(2L, "cats");
		order.verify(searchRepository).trimToMostRecent(2L, 20);
		order.verify(searchRepository).findByAppUserAndSearchTerm(bob, "cats");
	}

	@Test
	void createSearch_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> searchService.createSearch(request("cats"), "ghost"));

		// Assert
		verifyNoInteractions(searchRepository, mappingMethods);
	}

	// Replays a "clear all" from another tab committing between the upsert and
	// the read-back: the row is gone, so the caller gets a 404 rather than a
	// NoSuchElementException (a 500).
	@Test
	void createSearch_throwsNotFound_whenRowGoneBeforeReadBack() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(searchRepository.findByAppUserAndSearchTerm(bob, "cats")).thenReturn(Optional.empty());

		// Act
		NotFoundException e = assertThrows(NotFoundException.class,
		      () -> searchService.createSearch(request("cats"), "bob"));

		// Assert
		assertEquals("Search 'cats' was not found.", e.getMessage());
		verifyNoInteractions(mappingMethods);
	}

	// ---------------------------------------------------------------- list recents

	// The exact-argument stub proves the recents are bob's own.
	@Test
	void getSearchesForUser_returnsMappedPage() {
		// Arrange
		RecentSearch recent = new RecentSearch();
		GetSearchResponse response = new GetSearchResponse();
		Page<RecentSearch> page = new PageImpl<>(List.of(recent), ONE_PER_PAGE, 5);
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(searchRepository.findByAppUser(bob, ONE_PER_PAGE)).thenReturn(page);
		when(mappingMethods.mapRecentSearchToGetSearchResponse(recent)).thenReturn(response);

		// Act
		Page<GetSearchResponse> result = searchService.getSearchesForUser("bob", ONE_PER_PAGE);

		// Assert
		assertSame(response, result.getContent().get(0));
		assertEquals(5, result.getTotalElements());
	}

	@Test
	void getSearchesForUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> searchService.getSearchesForUser("ghost", ONE_PER_PAGE));

		// Assert
		verifyNoInteractions(searchRepository, mappingMethods);
	}

	// ---------------------------------------------------------------- delete one

	// The delete is scoped to bob in the query itself, so one row removed is
	// the whole success path. No verify: strict stubs fail an unused stub, so
	// the stubbed delete already proves it ran with (9, bob), and returning
	// normally is the assertion.
	@Test
	void deleteSearchForUser_deletesOwnSearch() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(searchRepository.deleteByIdAndAppUser(9L, bob)).thenReturn(1);

		// Act
		searchService.deleteSearchForUser("bob", 9L);
	}

	// Someone else's id deletes 0 rows, the same as a missing one, so both get
	// this 404 and nobody can probe which ids exist.
	@Test
	void deleteSearchForUser_throwsNotFound_whenMissingOrSomeoneElses() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));
		when(searchRepository.deleteByIdAndAppUser(9L, bob)).thenReturn(0);

		// Act
		NotFoundException e = assertThrows(NotFoundException.class, () -> searchService.deleteSearchForUser("bob", 9L));

		// Assert
		assertEquals("Search 9 was not found.", e.getMessage());
	}

	@Test
	void deleteSearchForUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> searchService.deleteSearchForUser("ghost", 9L));

		// Assert
		verifyNoInteractions(searchRepository);
	}

	// ---------------------------------------------------------------- delete all

	@Test
	void deleteAllSearchesForUser_deletesOnlyCallersSearches() {
		// Arrange
		when(appUserRepository.findByUsername("bob")).thenReturn(Optional.of(bob));

		// Act
		searchService.deleteAllSearchesForUser("bob");

		// Assert
		verify(searchRepository).deleteAllByAppUser(bob);
	}

	@Test
	void deleteAllSearchesForUser_throwsNotFound_whenUserMissing() {
		// Arrange
		when(appUserRepository.findByUsername("ghost")).thenReturn(Optional.empty());

		// Act
		assertThrows(NotFoundException.class, () -> searchService.deleteAllSearchesForUser("ghost"));

		// Assert
		verify(searchRepository, never()).deleteAllByAppUser(any());
	}
}
