package com.instragram.project.repository;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.RecentSearch;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SearchRepository extends JpaRepository<RecentSearch, Long> {

	Optional<RecentSearch> findByAppUserAndSearchTerm(AppUser appUser, String searchTerm);

	/**
	 * Inserts a search, or bumps created_at if the user already searched this term,
	 * so it moves back to the top. Safe under concurrent requests. Native (no ON
	 * CONFLICT in JPQL), so created_at is set in SQL.
	 */
	@Modifying
	@Query(value = """
	      INSERT INTO recent_searches (app_user_id, search_term, created_at)
	      VALUES (:userId, :searchTerm, now())
	      ON CONFLICT (app_user_id, search_term) DO UPDATE SET created_at = EXCLUDED.created_at
	      """, nativeQuery = true)
	int upsert(@Param("userId") Long userId, @Param("searchTerm") String searchTerm);

	@Modifying
	@Query(value = """
	      DELETE FROM recent_searches
	      WHERE app_user_id = :appUserId
	      AND id NOT IN (
	                        SELECT id
	                        FROM recent_searches
	                        WHERE app_user_id = :appUserId
	                        ORDER BY created_at DESC
	                        LIMIT :keep
	                     )
	      """, nativeQuery = true)
	void trimToMostRecent(@Param("appUserId") Long appUserId, @Param("keep") int keep);

	Page<RecentSearch> findByAppUser(AppUser appUser, Pageable pageable);

	/**
	 * Scoped to the owner, so another user's search id matches 0 rows. An explicit
	 * query because a derived deleteBy returning long makes Spring Data return the
	 * entity instead (ClassCastException).
	 */
	@Modifying
	@Query("""
	      DELETE FROM RecentSearch r
	      WHERE r.id = :id
	      AND r.appUser = :appUser
	      """)
	int deleteByIdAndAppUser(@Param("id") Long id, @Param("appUser") AppUser appUser);

	@Modifying
	@Query("""
	      DELETE FROM RecentSearch r
	      WHERE r.appUser = :appUser
	      """)
	void deleteAllByAppUser(@Param("appUser") AppUser appUser);

}
