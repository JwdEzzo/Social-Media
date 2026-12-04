package com.instragram.project.repository;

import com.instragram.project.enums.NotificationType;
import com.instragram.project.model.Notification;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

	/**
	 * Ordering comes from the Pageable so the caller can sort, hence no OrderBy in
	 * the name
	 */
	Page<Notification> findByRecipientId(Long recipientId, Pageable pageable);
	List<Notification> findByRecipientIdAndIsRead(Long recipientId, boolean isRead);
	long countByRecipientIdAndIsRead(Long recipientId, boolean isRead);
	boolean existsByIdAndRecipientId(Long notificationId, Long recipientId);

	/**
	 * Delete by all three fields — uniquely identifies the notification
	 */
	void deleteByRecipientIdAndSenderIdAndNotificationTypeAndEntityId(Long recipientId, Long senderId,
	      NotificationType type, Long entityId);

	/**
	 * For follow/follow request — no entityId involved
	 */
	void deleteByRecipientIdAndSenderIdAndNotificationType(Long recipientId, Long senderId, NotificationType type);

	/*
	 * Cleanup when content is deleted. entity_id has no FK, so these rows are not
	 * removed by the DB cascades. Each type stores a different id in entityId,
	 * hence the separate type lists. Run them before deleting the content: the
	 * subqueries need the comments and replies to still exist.
	 */

	/** Notifications about a post, its comments and their replies */
	@Modifying
	@Query("""
	      delete from Notification n
	      where (n.notificationType in :postIdTypes and n.entityId = :postId)
	         or (n.notificationType in :commentIdTypes
	             and n.entityId in (select c.id from Comment c where c.post.id = :postId))
	         or (n.notificationType in :replyIdTypes
	             and n.entityId in (select r.id from CommentReply r where r.comment.post.id = :postId))
	      """)
	void deleteAllForPost(@Param("postId") Long postId, @Param("postIdTypes") List<NotificationType> postIdTypes,
	      @Param("commentIdTypes") List<NotificationType> commentIdTypes,
	      @Param("replyIdTypes") List<NotificationType> replyIdTypes);

	/** Notifications about a comment and its replies */
	@Modifying
	@Query("""
	      delete from Notification n
	      where (n.notificationType in :commentIdTypes and n.entityId = :commentId)
	         or (n.notificationType in :replyIdTypes
	             and n.entityId in (select r.id from CommentReply r where r.comment.id = :commentId))
	      """)
	void deleteAllForComment(@Param("commentId") Long commentId,
	      @Param("commentIdTypes") List<NotificationType> commentIdTypes,
	      @Param("replyIdTypes") List<NotificationType> replyIdTypes);

	/** Notifications about one reply */
	@Modifying
	@Query("delete from Notification n where n.notificationType in :replyIdTypes and n.entityId = :replyId")
	void deleteAllForReply(@Param("replyId") Long replyId, @Param("replyIdTypes") List<NotificationType> replyIdTypes);

	/**
	 * Notifications about everything deleting this account removes: its posts,
	 * the comments on them or by it, and the replies under those comments or by
	 * it. The FK cascades already take the ones it sent or received; this is for
	 * the ones between two other users, like a like on someone else's reply under
	 * one of its comments.
	 */
	@Modifying
	@Query("""
	      delete from Notification n
	      where (n.notificationType in :postIdTypes
	             and n.entityId in (select p.id from Post p where p.appUser.id = :userId))
	         or (n.notificationType in :commentIdTypes
	             and n.entityId in (select c.id from Comment c
	                                where c.appUser.id = :userId or c.post.appUser.id = :userId))
	         or (n.notificationType in :replyIdTypes
	             and n.entityId in (select r.id from CommentReply r
	                                where r.appUser.id = :userId
	                                   or r.comment.appUser.id = :userId
	                                   or r.comment.post.appUser.id = :userId))
	      """)
	void deleteAllForAccount(@Param("userId") Long userId, @Param("postIdTypes") List<NotificationType> postIdTypes,
	      @Param("commentIdTypes") List<NotificationType> commentIdTypes,
	      @Param("replyIdTypes") List<NotificationType> replyIdTypes);

	/**
	 * Get the first 3 notifications
	 */
	List<Notification> findFirst3ByRecipientIdOrderByCreatedAtDesc(Long recipientId);
}