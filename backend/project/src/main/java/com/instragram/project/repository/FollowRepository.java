package com.instragram.project.repository;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Follow;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FollowRepository extends JpaRepository<Follow, Long> {

	Optional<Follow> findByFollowerAndFollowing(AppUser follower, AppUser following);

	long countByFollower(AppUser follower);

	long countByFollowing(AppUser following);

	boolean existsByFollowerAndFollowing(AppUser follower, AppUser following);

	/**
	 * Delete a follow by follower and following; returns the rows deleted (0 when a
	 * concurrent request got there first)
	 */
	@Modifying
	@Query("""
	      DELETE FROM Follow f
	      WHERE f.follower = :follower
	      AND f.following = :following
	      """)
	int deleteByFollowerAndFollowing(@Param("follower") AppUser follower, @Param("following") AppUser following);

	/**
	 * Insert a follow unless one exists; returns the rows inserted (0 when a
	 * concurrent request got there first). <br>
	 * Native because JPQL has no ON CONFLICT; @PrePersist does not run here, so
	 * followed_at is set in SQL.
	 */
	@Modifying
	@Query(value = """
	      INSERT INTO follows (follower_id, following_id, followed_at)
	      VALUES (:followerId, :followingId, now())
	      ON CONFLICT (follower_id, following_id) DO NOTHING
	      """, nativeQuery = true)
	int insertIfAbsent(@Param("followerId") Long followerId, @Param("followingId") Long followingId);

	List<Follow> findByFollower(AppUser follower);

	/**
	 * AppUser is the main alias because Spring Data appends the client's sort to it:
	 * {@code ?sort=username} must become {@code u.username}. The count can stay on
	 * Follow, since (follower, following) is unique.
	 */
	@Query(value = """
	      SELECT u
	      FROM AppUser u
	      WHERE u.id IN (SELECT f.follower.id FROM Follow f WHERE f.following.id = :userId)
	      """, countQuery = """
	      SELECT COUNT(f)
	      FROM Follow f
	      WHERE f.following.id = :userId
	      """)
	Page<AppUser> findFollowersByUserId(@Param("userId") Long userId, Pageable pageable);

	@Query(value = """
	      SELECT u
	      FROM AppUser u
	      WHERE u.id IN (SELECT f.following.id FROM Follow f WHERE f.follower.id = :userId)
	      """, countQuery = """
	      SELECT COUNT(f)
	      FROM Follow f
	      WHERE f.follower.id = :userId
	      """)
	Page<AppUser> findFollowingsByUserId(@Param("userId") Long userId, Pageable pageable);

}
