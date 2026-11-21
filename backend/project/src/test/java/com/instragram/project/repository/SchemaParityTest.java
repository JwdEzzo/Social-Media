package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Smoke test for the test schema itself: every unique rule a native {@code ON CONFLICT} relies
 * on must exist. Without one, Postgres rejects the insert with "there is no unique or exclusion
 * constraint matching the ON CONFLICT specification", and every downstream toggle test would fail
 * with that misleading error instead of pointing here.
 *
 * <p>
 * Columns are compared as an alphabetically sorted list because {@code ON CONFLICT (a, b)} matches
 * an index on {@code (b, a)} too; the order is irrelevant to the inference.
 */
class SchemaParityTest extends RepositoryTestBase {

	@Autowired
	private JdbcTemplate jdbc;

	private record UniqueIndex(String name, String columns, boolean partial, String definition) {
	}

	/** Every unique, non-primary-key index on {@code table}. */
	private List<UniqueIndex> uniqueIndexesOn(String table) {
		return jdbc.query("""
		      SELECT ic.relname AS name,
		             string_agg(a.attname, ',' ORDER BY a.attname) AS columns,
		             i.indpred IS NOT NULL AS partial,
		             pg_get_indexdef(i.indexrelid) AS definition
		      FROM pg_index i
		      JOIN pg_class t  ON t.oid = i.indrelid
		      JOIN pg_class ic ON ic.oid = i.indexrelid
		      JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY (i.indkey)
		      WHERE t.relname = ? AND i.indisunique AND NOT i.indisprimary
		      GROUP BY ic.relname, i.indpred, i.indexrelid
		      """, (rs, n) -> new UniqueIndex(rs.getString("name"), rs.getString("columns"),
		      rs.getBoolean("partial"), rs.getString("definition")), table);
	}

	/*
	 * One row per plain ON CONFLICT (cols) DO NOTHING / DO UPDATE in the repositories. The index
	 * must be non-partial: an ON CONFLICT without a WHERE cannot use a partial index.
	 *
	 * An empty name means the entity leaves the constraint unnamed (follows, post_likes) and
	 * Hibernate generates one, so only the columns can be checked.
	 */
	// Catches an entity losing (or renaming) the @UniqueConstraint that a toggle's
	// ON CONFLICT depends on.
	@ParameterizedTest(name = "{0} ({2}) {1}")
	@CsvSource({ //
	      "comment_likes,       uq_comment_like,       'app_user_id,comment_id'", //
	      "comment_reply_likes, uq_comment_reply_like, 'app_user_id,comment_reply_id'", //
	      "post_saves,          uq_post_save,          'app_user_id,post_id'", //
	      "recent_searches,     uq_recent_search,      'app_user_id,search_term'", //
	      "follows,             ,                      'follower_id,following_id'", //
	      "post_likes,          ,                      'app_user_id,post_id'" //
	})
	void uniqueIndex_exists_forEachOnConflictTarget(String table, String name, String columns) {
		// Act
		List<UniqueIndex> indexes = uniqueIndexesOn(table);

		// Assert
		boolean found = indexes.stream()
		                       .anyMatch(ix -> ix.columns()
		                                         .equals(columns)
		                             && !ix.partial()
		                             && (name == null || ix.name()
		                                                   .equals(name)));
		assertTrue(found, "no full unique index " + (name == null ? "" : name + " ") + "on " + table + " ("
		      + columns + "); found " + indexes);
	}

	// The follow-request ON CONFLICT repeats "WHERE status = 'PENDING'", so it needs this exact
	// partial index from schema-extras.sql. Catches the script not running (wrong location, or run
	// before Hibernate created the table) or losing its WHERE, which would turn the index into a
	// plain unique one and block a new request after a declined one.
	@Test
	void pendingFollowRequestIndex_isPartialOnPending() {
		// Act
		UniqueIndex index = uniqueIndexesOn("follow_requests").stream()
		                                                      .filter(ix -> ix.name()
		                                                                      .equals("uq_pending_follow_request"))
		                                                      .findFirst()
		                                                      .orElseThrow(() -> new AssertionError(
		                                                            "uq_pending_follow_request missing"));

		// Assert
		assertEquals("receiver_user_id,requester_user_id", index.columns());
		assertTrue(index.partial());
		assertTrue(index.definition()
		                .contains("WHERE"),
		      index.definition());
		assertTrue(index.definition()
		                .contains("'PENDING'"),
		      index.definition());
	}
}
