package com.instragram.project.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/**
 * Recent searches as the search box uses them: save, dedupe, the cap at 20, and deleting one or
 * all.
 *
 * <p>
 * <b>Why the whole stack.</b> {@code SearchRepositoryTest} proves {@code upsert} and
 * {@code trimToMostRecent} one call at a time, and {@code SearchServiceTest} sees them as mocks
 * in the right order. Neither sees the sequence {@code createSearch} really runs in one
 * transaction: a native upsert, a native trim, then a JPA read of the same row for the response.
 * Neither {@code @Modifying} query clears the persistence context, so that last read is the
 * method to watch for a stale entity (see the repeated-term test).
 *
 * <p>
 * Every search is its own POST, so its own transaction, and Postgres's {@code now()} (the
 * transaction's start time) differs from one search to the next; the order assertions rely on
 * that. {@code GET /recent} pages 10 by default, so the cap is read from
 * {@code page.totalElements} with {@code size=50}.
 */
class SearchFlowTest extends IntegrationTestBase {

	private static final String RECENT = "/api/instagram/searches/recent";

	private AppUser alice;
	private AppUser bob;

	@BeforeEach
	void cast() {
		alice = givenUser("alice001");
		bob = givenUser("bob00001");
	}

	/**
	 * alice searches 25 terms: her recents hold the newest 20, newest first (term25 down to
	 * term06), and term01 to term05 are gone from the table. Catches a missing or misplaced trim
	 * (25 rows), a trim that keeps the oldest, and a list sorted oldest first. The row count is
	 * what a paged response alone can't rule out.
	 */
	@Test
	void twentyFiveSearches_keepTheNewest20_newestFirst() throws Exception {
		for (int i = 1; i <= 25; i++) {
			search(alice, "term%02d".formatted(i));
		}

		mvc.perform(getAs(alice, RECENT + "?size=50"))
		   .andExpect(status().isOk())
		   .andExpect(jsonPath("$.page.totalElements").value(20))
		   .andExpect(jsonPath("$.content[0].searchTerm").value("term25"))
		   .andExpect(jsonPath("$.content[19].searchTerm").value("term06"))
		   .andExpect(jsonPath("$.content[*].searchTerm").value(not(hasItems("term01", "term05"))));
		assertThat(count("SELECT count(*) FROM recent_searches WHERE app_user_id = ?", alice.getId())).isEqualTo(20);
	}

	/**
	 * alice searches lake, forest, then lake again: still one lake row (same id), it is back on
	 * top, and the second response carries the <b>bumped</b> time, the one now in the DB. Catches a
	 * duplicate row (the unique key would make it a 500), a repeat that doesn't move the term up,
	 * and a stale response.
	 *
	 * <p>
	 * <b>Stale-context check.</b> {@code createSearch} bumps {@code created_at} with a native
	 * upsert and then reads the row through JPA. Without {@code clearAutomatically}, the read would
	 * return an already-managed {@code RecentSearch} with its old time if one were in the
	 * persistence context. None is today (nothing in the request loads it before the upsert), so the
	 * response must equal the DB's {@code created_at} and be later than the first search's.
	 */
	@Test
	void repeatingATerm_keepsOneRow_movesItToTheTop_andTheResponseIsFresh() throws Exception {
		String first = search(alice, "lake");
		search(alice, "forest");

		// step: lake again
		String again = search(alice, "lake");

		long id = ((Number) JsonPath.read(again, "$.id")).longValue();
		assertThat(id).isEqualTo(((Number) JsonPath.read(first, "$.id")).longValue());
		LocalDateTime bumped = LocalDateTime.parse(JsonPath.read(again, "$.createdAt"));
		assertThat(bumped).isAfter(LocalDateTime.parse(JsonPath.read(first, "$.createdAt")));
		assertThat(bumped).isEqualTo(
		      jdbc.queryForObject("SELECT created_at FROM recent_searches WHERE id = ?", LocalDateTime.class, id));

		mvc.perform(getAs(alice, RECENT))
		   .andExpect(jsonPath("$.content[*].searchTerm").value(contains("lake", "forest")));
	}

	/**
	 * At the cap, repeating the oldest term bumps it to the top and deletes nothing: still 20, with
	 * term02 (now the oldest) kept. Catches a trim that runs before the upsert or counts the
	 * repeat as a new row (term02 would be dropped).
	 */
	@Test
	void repeatingTheOldestTermAtTheCap_bumpsIt_andDeletesNothing() throws Exception {
		for (int i = 1; i <= 20; i++) {
			search(alice, "term%02d".formatted(i));
		}

		search(alice, "term01");

		mvc.perform(getAs(alice, RECENT + "?size=50"))
		   .andExpect(jsonPath("$.page.totalElements").value(20))
		   .andExpect(jsonPath("$.content[0].searchTerm").value("term01"))
		   .andExpect(jsonPath("$.content[19].searchTerm").value("term02"));
	}

	/**
	 * alice deletes one of her searches (204, gone from her list); bob tries to delete her other
	 * one and gets 404, and it stays. Catches a delete not scoped to the caller.
	 *
	 * <p>
	 * Designed status: 404 "Search {id} was not found." for someone else's id, the same as for a
	 * missing one ({@code SearchService.deleteSearchForUser}: {@code deleteByIdAndAppUser} matches 0
	 * rows), so ids can't be probed. The count check is what bob's 404 can't show: that nothing was
	 * deleted on the way.
	 */
	@Test
	void deletingOneSearch_worksOnlyForItsOwner() throws Exception {
		long lakeId = idOf(search(alice, "lake"));
		long forestId = idOf(search(alice, "forest"));

		// step: alice deletes lake
		mvc.perform(delete(RECENT + "/" + lakeId).header(HttpHeaders.AUTHORIZATION, bearer(alice)))
		   .andExpect(status().isNoContent());
		mvc.perform(getAs(alice, RECENT)).andExpect(jsonPath("$.content[*].searchTerm").value(contains("forest")));

		// step: bob tries alice's forest
		mvc.perform(delete(RECENT + "/" + forestId).header(HttpHeaders.AUTHORIZATION, bearer(bob)))
		   .andExpect(status().isNotFound())
		   .andExpect(jsonPath("$.message").value("Search " + forestId + " was not found."));
		assertThat(count("SELECT count(*) FROM recent_searches WHERE id = ?", forestId)).isEqualTo(1);
	}

	/**
	 * alice clears all her searches: her list is empty, and bob's search is untouched. Catches a
	 * clear-all that isn't scoped to the caller.
	 */
	@Test
	void deletingAllSearches_clearsOnlyMine() throws Exception {
		search(alice, "lake");
		search(alice, "forest");
		search(bob, "lake");

		mvc.perform(delete(RECENT).header(HttpHeaders.AUTHORIZATION, bearer(alice))).andExpect(status().isNoContent());

		mvc.perform(getAs(alice, RECENT)).andExpect(jsonPath("$.page.totalElements").value(0));
		mvc.perform(getAs(bob, RECENT)).andExpect(jsonPath("$.content[*].searchTerm").value(contains("lake")));
	}

	/** Saves {@code term} as {@code user}'s recent search over HTTP and returns the 201 body. */
	private String search(AppUser user, String term) throws Exception {
		return mvc.perform(post(RECENT).header(HttpHeaders.AUTHORIZATION, bearer(user))
		                               .contentType(MediaType.APPLICATION_JSON)
		                               .content("""
		                                     {"searchTerm": "%s"}
		                                     """.formatted(term)))
		          .andExpect(status().isCreated())
		          .andExpect(jsonPath("$.searchTerm").value(term))
		          .andReturn()
		          .getResponse()
		          .getContentAsString();
	}

	private static long idOf(String body) {
		return ((Number) JsonPath.read(body, "$.id")).longValue();
	}
}
