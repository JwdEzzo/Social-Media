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
 * Recent searches as the search box uses them: save, dedupe, the cap at 20, delete. Each search
 * is its own POST, so its own transaction and its own {@code now()}; the order checks rely on it.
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
	 * 25 searches leave the newest 20, newest first, and term01-05 gone from the table. Catches a
	 * missing trim, one that keeps the oldest, and an oldest-first sort.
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
	 * lake, forest, lake: still one lake row, back on top, and the response carries the bumped time.
	 * {@code createSearch} reads the row through JPA after a native upsert, so a managed copy loaded
	 * earlier in the request would make the response stale.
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
	 * alice deletes one of her searches; bob gets 404 for her other one and it stays. Same 404 as a
	 * missing id, so ids can't be probed.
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
