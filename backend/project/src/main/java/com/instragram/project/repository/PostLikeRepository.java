package com.instragram.project.repository;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostLike;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PostLikeRepository extends JpaRepository<PostLike, Long> {

	Optional<PostLike> findByAppUserAndPost(AppUser appUser, Post post);

	List<PostLike> findByPost(Post post);

	Page<PostLike> findByAppUser(AppUser appUser, Pageable pageable);

	long countByPost(Post post);

	boolean existsByAppUserAndPost(AppUser appUser, Post post);

	/**
	 * Delete a like by user and post; returns the rows deleted (0 when a concurrent
	 * request got there first)
	 */
	@Modifying
	@Query("""
	      DELETE FROM PostLike pl
	      WHERE pl.appUser = :appUser
	      AND pl.post = :post
	      """)
	int deleteByAppUserAndPost(@Param("appUser") AppUser appUser, @Param("post") Post post);

	/**
	 * Inserts a like unless one exists; returns the rows inserted (0 when a concurrent
	 * request got there first). Native (no ON CONFLICT in JPQL), so created_at is set
	 * in SQL, and the id comes from the sequence via nextval.
	 */
	@Modifying
	@Query(value = """
	      INSERT INTO post_likes (id, app_user_id, post_id, created_at)
	      VALUES (nextval('post_likes_seq'), :userId, :postId, now())
	      ON CONFLICT (app_user_id, post_id) DO NOTHING
	      """, nativeQuery = true)
	int insertIfAbsent(@Param("userId") Long userId, @Param("postId") Long postId);

	/**
	 * Users who liked a post, most recent like first
	 */
	@Query("""
	      SELECT pl.appUser
	      FROM PostLike pl
	      WHERE pl.post.id = :postId
	      ORDER BY pl.createdAt DESC
	      """)
	Page<AppUser> findLikersByPostId(@Param("postId") Long postId, Pageable pageable);
}
