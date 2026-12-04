package com.instragram.project.repository;

import com.instragram.project.model.AppUser;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

	/**
	 * Delete an account with one SQL statement. The database removes its rows
	 * through the ON DELETE CASCADE on every child FK (@OnDelete), so nothing is
	 * loaded. Don't use delete(user) for accounts: it cascades in memory through
	 * AppUser.posts/comments/likes, and once another user's post is in the session
	 * with a collection holding one of this user's comments or likes, the flush
	 * fails with TransientObjectException (B52). Needs a transaction.
	 */
	@Modifying
	@Query("delete from AppUser au where au.id = :id")
	void deleteAccountById(@Param("id") Long id);

	Optional<AppUser> findByUsername(String username);

	Optional<AppUser> findByEmail(String email);

	/**
	 * Existence checks for sign-up: cheaper than findBy*, and they state intent.
	 */
	boolean existsByUsername(String username);

	boolean existsByEmail(String email);

	/**
	 * Find users excluding the current user, one page at a time
	 */
	Page<AppUser> findByUsernameNot(String username, Pageable pageable);

	/**
	 * Search users by username (not case sensitive). The term is matched
	 * literally: Spring Data's escape() escapes the LIKE wildcards % and _, so
	 * "%" doesn't match everyone.
	 */
	@Query(value = """
	      SELECT au
	      FROM AppUser au
	      WHERE LOWER(au.username) LIKE LOWER(CONCAT('%', :#{escape(#username)}, '%')) ESCAPE :#{escapeCharacter()}
	      """, countQuery = """
	      SELECT COUNT(au)
	      FROM AppUser au
	      WHERE LOWER(au.username) LIKE LOWER(CONCAT('%', :#{escape(#username)}, '%')) ESCAPE :#{escapeCharacter()}
	      """)
	Page<AppUser> findByUsernameContaining(@Param("username") String username, Pageable pageable);
}