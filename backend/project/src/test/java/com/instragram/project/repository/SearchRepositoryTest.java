package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.RecentSearch;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Postgres {@code now()} is the transaction start time, and every test is one transaction, so
 * several upserts in a test would all get the same {@code created_at}. Tests that need an order
 * set the timestamps explicitly instead.
 *
 * <p>
 * Not tested (plain derived): {@code findByAppUserAndSearchTerm}, {@code findByAppUser}.
 */
class SearchRepositoryTest extends RepositoryTestBase {

	private static final LocalDateTime BASE = LocalDateTime.of(2026, 1, 1, 0, 0);

	@Autowired
	private SearchRepository repository;

	private AppUser alice;
	private AppUser bob;

	@BeforeEach
	void users() {
		alice = user("alice001");
		bob = user("bob00001");
	}

	private RecentSearch search(AppUser user, String term) {
		RecentSearch s = new RecentSearch();
		s.setAppUser(user);
		s.setSearchTerm(term);
		return em.persist(s);
	}

	/**
	 * Inserts {@code count} searches "t00", "t01", … where a higher number is newer (t00 is BASE
	 * plus 0 days). Rows go in a shuffled order (k * 7 mod count visits every i once while count is
	 * not a multiple of 7), so id order differs from time order and an ORDER BY on id would keep
	 * the wrong rows.
	 */
	private void searchesByAge(AppUser user, int count) {
		for (int k = 0; k < count; k++) {
			int i = (k * 7) % count;
			jdbc.update("INSERT INTO recent_searches (app_user_id, search_term, created_at) VALUES (?, ?, ?)",
			      user.getId(), "t%02d".formatted(i), Timestamp.valueOf(BASE.plusDays(i)));
		}
	}

	private long searchCount(AppUser user) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM recent_searches WHERE app_user_id = ?", Long.class,
		      user.getId());
	}

	private Set<String> terms(AppUser user) {
		return new HashSet<>(jdbc.queryForList("SELECT search_term FROM recent_searches WHERE app_user_id = ?",
		      String.class, user.getId()));
	}

	// ---- upsert ----

	// A first-time term inserts one row. Native SQL skips @PrePersist, so created_at comes from the
	// INSERT; the recent list sorts on it, and a null would sort first in DESC order.
	@Test
	void upsert_insertsWithCreatedAt_whenTermIsNew() {
		// Act
		int affected = repository.upsert(alice.getId(), "cats");

		// Assert
		assertEquals(1, affected);
		Timestamp createdAt = jdbc.queryForObject(
		      "SELECT created_at FROM recent_searches WHERE app_user_id = ? AND search_term = ?", Timestamp.class,
		      alice.getId(), "cats");
		assertNotNull(createdAt);
	}

	/*
	 * Searching a term again moves it back to the top: same row (same id), created_at bumped, no
	 * second row. The old createdAt is set after persist (@PrePersist overwrites it) and is far in
	 * the past, so "bumped" is visible even though now() is the transaction start. DO UPDATE counts
	 * the updated row, so the result is 1, not 0 as with DO NOTHING.
	 */
	@Test
	void upsert_bumpsCreatedAtOfSameRow_whenTermAlreadySearched() {
		// Arrange
		RecentSearch existing = search(alice, "cats");
		existing.setCreatedAt(LocalDateTime.of(2020, 1, 1, 0, 0));
		flushAndClear();

		// Act
		int affected = repository.upsert(alice.getId(), "cats");

		// Assert
		assertEquals(1, affected);
		assertEquals(1, searchCount(alice));
		RecentSearch after = repository.findById(existing.getId())
		                               .orElseThrow();
		assertTrue(after.getCreatedAt()
		                .isAfter(LocalDateTime.of(2020, 1, 1, 0, 0)));
	}

	// The conflict target includes the user: bob searching alice's term gets his own row, and
	// alice's row is not touched. Catches a unique rule on search_term alone.
	@Test
	void upsert_insertsSeparateRow_whenAnotherUserSearchedSameTerm() {
		// Arrange
		RecentSearch alices = search(alice, "cats");
		alices.setCreatedAt(LocalDateTime.of(2020, 1, 1, 0, 0));
		flushAndClear();

		// Act
		repository.upsert(bob.getId(), "cats");

		// Assert
		assertEquals(1, searchCount(alice));
		assertEquals(1, searchCount(bob));
		assertEquals(LocalDateTime.of(2020, 1, 1, 0, 0), repository.findById(alices.getId())
		                                                           .orElseThrow()
		                                                           .getCreatedAt());
	}

	// ---- trimToMostRecent ----

	/*
	 * alice has 25, bob has 25. Trimming alice to 20 keeps her newest 20 (t05..t24) and leaves
	 * bob's 25 alone. Without the outer "WHERE app_user_id" the NOT IN list holds only alice's ids,
	 * so every one of bob's rows would be deleted.
	 */
	@Test
	void trimToMostRecent_keepsNewestForThatUserOnly() {
		// Arrange
		searchesByAge(alice, 25);
		searchesByAge(bob, 25);

		// Act
		repository.trimToMostRecent(alice.getId(), 20);

		// Assert
		Set<String> newest20 = IntStream.rangeClosed(5, 24)
		                                .mapToObj("t%02d"::formatted)
		                                .collect(Collectors.toSet());
		assertEquals(newest20, terms(alice));
		assertEquals(25, searchCount(bob));
	}

	// Under the limit nothing is deleted. Catches an off-by-one or a LIMIT that drops the newest.
	@Test
	void trimToMostRecent_keepsAll_whenUnderLimit() {
		// Arrange
		searchesByAge(alice, 3);

		// Act
		repository.trimToMostRecent(alice.getId(), 20);

		// Assert
		assertEquals(Set.of("t00", "t01", "t02"), terms(alice));
	}

	// ---- deleteByIdAndAppUser ----

	// Removing one recent search: 1 for the owner's row, and the user's other row stays.
	@Test
	void deleteByIdAndAppUser_deletesOwnRow() {
		// Arrange
		RecentSearch cats = search(alice, "cats");
		search(alice, "dogs");
		flushAndClear();

		// Act
		int deleted = repository.deleteByIdAndAppUser(cats.getId(), alice);

		// Assert
		assertEquals(1, deleted);
		assertEquals(Set.of("dogs"), terms(alice));
	}

	// The ownership scope: bob passing alice's search id deletes nothing (0, which the service
	// turns into a 404) and the row survives. Catches the appUser condition being dropped.
	@Test
	void deleteByIdAndAppUser_returnsZeroAndKeepsRow_forAnotherUsersSearch() {
		// Arrange
		RecentSearch alices = search(alice, "cats");
		flushAndClear();

		// Act
		int deleted = repository.deleteByIdAndAppUser(alices.getId(), bob);

		// Assert
		assertEquals(0, deleted);
		assertEquals(1, searchCount(alice));
	}

	// ---- deleteAllByAppUser ----

	// "Clear all" empties alice's history only.
	@Test
	void deleteAllByAppUser_deletesOnlyThatUsersSearches() {
		// Arrange
		search(alice, "cats");
		search(alice, "dogs");
		search(bob, "cats");
		flushAndClear();

		// Act
		repository.deleteAllByAppUser(alice);

		// Assert
		assertEquals(0, searchCount(alice));
		assertEquals(List.of("cats"), List.copyOf(terms(bob)));
	}
}
