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
	 * One bulk DELETE; the DB's ON DELETE CASCADE FKs remove the rest. Don't use
	 * delete(user): its in-memory cascade can fail with TransientObjectException once
	 * another user's post is in the session. Needs a transaction.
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