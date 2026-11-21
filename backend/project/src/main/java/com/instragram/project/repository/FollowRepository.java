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

	/**
	 * Check if user1 follows user2
	 */
	Optional<Follow> findByFollowerAndFollowing(AppUser follower, AppUser following);

	/**
	 * Get following count for a user
	 */
	long countByFollower(AppUser follower);

	/**
	 * Get followers count for a user
	 */
	long countByFollowing(AppUser following);

	/**
	 * Check if user1 is following user2
	 */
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

	/**
	 * Get all follows for a user
	 */
	List<Follow> findByFollower(AppUser follower);

	/**
	 * AppUser is the main alias, not Follow, because Spring Data appends the
	 * client's sort to the main alias: {@code ?sort=username} must become
	 * {@code u.username}, which does not exist on Follow. <br>
	 * The count can stay on Follow because (follower, following) is unique, so
	 * each user appears at most once.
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
