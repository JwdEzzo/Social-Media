package com.instragram.project.repository;

import com.instragram.project.model.AppUser;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppUserRepository extends JpaRepository<AppUser, Long> {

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