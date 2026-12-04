package com.instragram.project.repository;

import com.instragram.project.enums.FollowRequestStatus;
import com.instragram.project.model.FollowRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FollowRequestRepository extends JpaRepository<FollowRequest, Long> {

	boolean existsByRequesterIdAndTargetIdAndStatus(Long requesterId, Long targetId, FollowRequestStatus status);

	/**
	 * Inserts a PENDING request unless one is pending; returns the rows inserted. The
	 * ON CONFLICT target repeats uq_pending_follow_request's WHERE, so old requests
	 * never block a new one. Native (no ON CONFLICT in JPQL), so status and
	 * created_at are set in SQL.
	 */
	@Modifying
	@Query(value = """
	      INSERT INTO follow_requests (requester_user_id, receiver_user_id, status, created_at)
	      VALUES (:requesterId, :targetId, 'PENDING', now())
	      ON CONFLICT (requester_user_id, receiver_user_id)
	      WHERE status = 'PENDING' DO NOTHING
	      """, nativeQuery = true)
	int insertPendingIfAbsent(@Param("requesterId") Long requesterId, @Param("targetId") Long targetId);

	/**
	 * Deletes the request only while it is PENDING; returns the rows deleted. One
	 * statement, so an accept or decline in between can't be undone.
	 */
	@Modifying
	@Query("DELETE FROM FollowRequest fr WHERE fr.id = :id AND fr.status = :status")
	int deleteByIdAndStatus(@Param("id") Long id, @Param("status") FollowRequestStatus status);

	Page<FollowRequest> findAllByTargetIdAndStatus(Long targetId, FollowRequestStatus status, Pageable pageable);

	/** Unpaged: acceptAllPendingRequests needs every pending request. */
	List<FollowRequest> findAllByTargetIdAndStatus(Long targetId, FollowRequestStatus status);

	Page<FollowRequest> findAllByRequesterIdAndStatus(Long requesterId, FollowRequestStatus status, Pageable pageable);

	Optional<FollowRequest> findByRequesterIdAndTargetId(Long requesterId, Long targetId);

	/**
	 * Only the PENDING request, not an older declined one between the same users.
	 */
	Optional<FollowRequest> findByRequesterIdAndTargetIdAndStatus(Long requesterId, Long targetId,
	      FollowRequestStatus status);

	long countByTargetIdAndStatus(Long targetId, FollowRequestStatus status);

	long countByRequesterIdAndStatus(Long requesterId, FollowRequestStatus status);
}