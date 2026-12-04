package com.instragram.project.repository;

import static com.instragram.project.enums.NotificationType.COMMENT;
import static com.instragram.project.enums.NotificationType.COMMENT_LIKE;
import static com.instragram.project.enums.NotificationType.FOLLOW;
import static com.instragram.project.enums.NotificationType.POST_LIKE;
import static com.instragram.project.enums.NotificationType.REPLY;
import static com.instragram.project.enums.NotificationType.REPLY_LIKE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.enums.NotificationType;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.Notification;
import com.instragram.project.model.Post;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * {@code entity_id} has no FK and holds a post, comment or reply id, whose sequences overlap in a
 * real DB. {@link #alignIdSequences()} makes the ids collide on purpose, and each test asserts
 * the collision first, so a delete that ignored the type fails.
 */
class NotificationRepositoryTest extends RepositoryTestBase {

	private static final List<NotificationType> POST_ID_TYPES = List.of(POST_LIKE);
	private static final List<NotificationType> COMMENT_ID_TYPES = List.of(COMMENT, COMMENT_LIKE);
	private static final List<NotificationType> REPLY_ID_TYPES = List.of(REPLY, REPLY_LIKE);

	@Autowired
	private NotificationRepository repository;

	private AppUser alice;
	private AppUser bob;

	@BeforeEach
	void users() {
		alice = user("alice001");
		bob = user("bob00001");
	}

	/** bob notifies alice; @PrePersist sets createdAt and isRead. */
	private Notification notification(NotificationType type, Long entityId) {
		return notification(alice, bob, type, entityId);
	}

	private Notification notification(AppUser recipient, AppUser sender, NotificationType type, Long entityId) {
		Notification n = new Notification();
		n.setRecipient(recipient);
		n.setSender(sender);
		n.setNotificationType(type);
		n.setEntityId(entityId);
		return em.persist(n);
	}

	/**
	 * Sets the posts, comment and comment_reply id sequences to one fresh value, so the next post,
	 * comment and reply persisted all get the same id. Sequences are outside the transaction, so
	 * the value is past anything other tests used.
	 */
	private void alignIdSequences() {
		Long next = jdbc.queryForObject("""
		      SELECT GREATEST(nextval(pg_get_serial_sequence('posts', 'id')),
		                      nextval(pg_get_serial_sequence('comment', 'id')),
		                      nextval(pg_get_serial_sequence('comment_reply', 'id'))) + 1
		      """, Long.class);
		for (String table : List.of("posts", "comment", "comment_reply")) {
			jdbc.queryForObject("SELECT setval(pg_get_serial_sequence(?, 'id'), ?, false)", Long.class, table, next);
		}
	}

	private Set<Long> remainingIds() {
		return repository.findAll()
		      .stream()
		      .map(Notification::getId)
		      .collect(Collectors.toSet());
	}

	// ---- deleteAllForPost ----

	/*
	 * Deleting post P drops notifications about P, its comments and their replies, nothing else.
	 * The persist order makes each surviving row share an entity_id with a deleted one, so only
	 * the type tells them apart.
	 */
	@Test
	void deleteAllForPost_deletesOnlyThatPostsTree_whenIdsCollideAcrossTypes() {
		// Arrange
		alignIdSequences();
		Post post = post(alice, "first"); // N
		Post otherPost = post(alice, "second"); // N + 1
		Comment otherComment = comment(bob, otherPost); // N
		Comment comment = comment(bob, post); // N + 1
		CommentReply otherReply = reply(bob, otherComment); // N
		CommentReply reply = reply(bob, comment); // N + 1
		assertEquals(post.getId(), otherComment.getId());
		assertEquals(post.getId(), otherReply.getId());
		assertEquals(otherPost.getId(), comment.getId());
		assertEquals(otherPost.getId(), reply.getId());

		notification(POST_LIKE, post.getId());
		notification(COMMENT, comment.getId());
		notification(COMMENT_LIKE, comment.getId());
		notification(REPLY, reply.getId());
		notification(REPLY_LIKE, reply.getId());
		Notification aboutOtherComment = notification(COMMENT, otherComment.getId()); // entity_id N, like the post
		Notification aboutOtherReply = notification(REPLY_LIKE, otherReply.getId()); // entity_id N
		Notification aboutOtherPost = notification(POST_LIKE, otherPost.getId()); // N + 1, like comment and reply
		Notification follow = notification(FOLLOW, null);
		flushAndClear();

		// Act
		repository.deleteAllForPost(post.getId(), POST_ID_TYPES, COMMENT_ID_TYPES, REPLY_ID_TYPES);
		em.clear(); // bulk delete bypasses the persistence context

		// Assert
		assertEquals(Set.of(aboutOtherComment.getId(), aboutOtherReply.getId(), aboutOtherPost.getId(), follow.getId()),
		      remainingIds());
	}

	// ---- deleteAllForComment ----

	/*
	 * Deleting comment C drops its own and its replies' notifications. The sibling comment is on
	 * the same post, so a reply subquery filtered by post would also take the sibling's reply.
	 */
	@Test
	void deleteAllForComment_deletesOnlyThatCommentsTree_whenIdsCollideAcrossTypes() {
		// Arrange
		alignIdSequences();
		Post post = post(alice, "first"); // N
		Comment comment = comment(bob, post); // N
		Comment sibling = comment(bob, post); // N + 1
		CommentReply siblingReply = reply(bob, sibling); // N
		CommentReply reply = reply(bob, comment); // N + 1
		assertEquals(comment.getId(), post.getId());
		assertEquals(comment.getId(), siblingReply.getId());
		assertEquals(reply.getId(), sibling.getId());

		notification(COMMENT, comment.getId());
		notification(COMMENT_LIKE, comment.getId());
		notification(REPLY, reply.getId());
		notification(REPLY_LIKE, reply.getId());
		Notification aboutPost = notification(POST_LIKE, post.getId()); // entity_id N, like the comment
		Notification aboutSiblingReply = notification(REPLY, siblingReply.getId()); // N
		Notification aboutSibling = notification(COMMENT, sibling.getId()); // N + 1, like the reply
		Notification follow = notification(FOLLOW, null);
		flushAndClear();

		// Act
		repository.deleteAllForComment(comment.getId(), COMMENT_ID_TYPES, REPLY_ID_TYPES);
		em.clear();

		// Assert
		assertEquals(Set.of(aboutPost.getId(), aboutSiblingReply.getId(), aboutSibling.getId(), follow.getId()),
		      remainingIds());
	}

	/*
	 * Why CommentService deletes notifications before the comment: the replies cascade away with
	 * it (@OnDelete), so the reply subquery would find nothing. This pins the hazard.
	 */
	@Test
	void deleteAllForComment_leavesReplyNotifications_whenCommentAlreadyDeleted() {
		// Arrange
		Comment comment = comment(bob, post(alice, "first"));
		CommentReply reply = reply(bob, comment);
		notification(COMMENT, comment.getId());
		Notification aboutReply = notification(REPLY, reply.getId());
		flushAndClear();
		jdbc.update("DELETE FROM comment WHERE id = ?", comment.getId()); // cascades to comment_reply

		// Act
		repository.deleteAllForComment(comment.getId(), COMMENT_ID_TYPES, REPLY_ID_TYPES);
		em.clear();

		// Assert
		assertEquals(Set.of(aboutReply.getId()), remainingIds());
	}

	// ---- deleteAllForReply ----

	/*
	 * Deleting reply R drops only R's notifications. Collisions: the post, the comment and R all
	 * share id N; the sibling reply (N + 1) is on the same comment.
	 */
	@Test
	void deleteAllForReply_deletesOnlyThatReplysNotifications_whenIdsCollideAcrossTypes() {
		// Arrange
		alignIdSequences();
		Post post = post(alice, "first"); // N
		Comment comment = comment(bob, post); // N
		CommentReply reply = reply(bob, comment); // N
		CommentReply sibling = reply(bob, comment); // N + 1
		assertEquals(reply.getId(), post.getId());
		assertEquals(reply.getId(), comment.getId());

		notification(REPLY, reply.getId());
		notification(REPLY_LIKE, reply.getId());
		Notification aboutPost = notification(POST_LIKE, post.getId());
		Notification aboutComment = notification(COMMENT, comment.getId());
		Notification aboutCommentLike = notification(COMMENT_LIKE, comment.getId());
		Notification aboutSibling = notification(REPLY, sibling.getId());
		flushAndClear();

		// Act
		repository.deleteAllForReply(reply.getId(), REPLY_ID_TYPES);
		em.clear();

		// Assert
		assertEquals(Set.of(aboutPost.getId(), aboutComment.getId(), aboutCommentLike.getId(), aboutSibling.getId()),
		      remainingIds());
	}

	// ---- deleteByRecipientIdAndSenderIdAndNotificationTypeAndEntityId ----

	// Unliking one post removes that one like notification. Catches entityId dropping out of the
	// filter (bob's like on the other post would go too) or sender (carol's like would go).
	@Test
	void deleteByRecipientIdAndSenderIdAndNotificationTypeAndEntityId_deletesOnlyThatOne() {
		// Arrange
		AppUser carol = user("carol001");
		Post post = post(alice, "first");
		Post otherPost = post(alice, "second");
		notification(POST_LIKE, post.getId());
		Notification otherPostLike = notification(POST_LIKE, otherPost.getId());
		Notification carolsLike = notification(alice, carol, POST_LIKE, post.getId());
		flushAndClear();

		// Act
		repository.deleteByRecipientIdAndSenderIdAndNotificationTypeAndEntityId(alice.getId(), bob.getId(), POST_LIKE,
		      post.getId());
		flushAndClear(); // derived delete removes loaded entities; flush writes the DELETE

		// Assert
		assertEquals(Set.of(otherPostLike.getId(), carolsLike.getId()), remainingIds());
	}

	// ---- reads ----

	/*
	 * The bell dropdown: alice's three newest, newest first, and never bob's. createdAt is set
	 * after persist (@PrePersist overwrites it) and out of persist order, so id order cannot fake
	 * the result.
	 */
	@Test
	void findFirst3ByRecipientIdOrderByCreatedAtDesc_returnsThreeNewest_forThatRecipientOnly() {
		// Arrange
		Notification jan = notification(FOLLOW, null);
		Notification apr = notification(FOLLOW, null);
		Notification feb = notification(FOLLOW, null);
		Notification mar = notification(FOLLOW, null);
		Notification bobsNewest = notification(bob, alice, FOLLOW, null);
		jan.setCreatedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
		apr.setCreatedAt(LocalDateTime.of(2026, 4, 1, 0, 0));
		feb.setCreatedAt(LocalDateTime.of(2026, 2, 1, 0, 0));
		mar.setCreatedAt(LocalDateTime.of(2026, 3, 1, 0, 0));
		bobsNewest.setCreatedAt(LocalDateTime.of(2026, 5, 1, 0, 0));
		flushAndClear();

		// Act
		List<Notification> result = repository.findFirst3ByRecipientIdOrderByCreatedAtDesc(alice.getId());

		// Assert
		assertEquals(List.of(apr.getId(), mar.getId(), feb.getId()), result.stream()
		      .map(Notification::getId)
		      .toList());
	}

	// The unread badge and "mark all read": only that recipient's rows with that isRead value.
	// isRead is set after persist because @PrePersist forces false.
	@Test
	void findAndCountByRecipientIdAndIsRead_filterByRecipientAndReadFlag() {
		// Arrange
		Notification unread1 = notification(FOLLOW, null);
		Notification unread2 = notification(FOLLOW, null);
		Notification read = notification(FOLLOW, null);
		notification(bob, alice, FOLLOW, null); // bob's unread
		read.setRead(true);
		flushAndClear();

		// Act + Assert
		assertEquals(Set.of(unread1.getId(), unread2.getId()), repository.findByRecipientIdAndIsRead(alice.getId(), false)
		      .stream()
		      .map(Notification::getId)
		      .collect(Collectors.toSet()));
		assertEquals(2, repository.countByRecipientIdAndIsRead(alice.getId(), false));
		assertEquals(1, repository.countByRecipientIdAndIsRead(alice.getId(), true));
	}

	// The ownership check before "mark as read": bob must not pass it for alice's notification.
	@Test
	void existsByIdAndRecipientId_isFalse_forAnotherUsersNotification() {
		// Arrange
		Notification alices = notification(FOLLOW, null);
		flushAndClear();

		// Act + Assert
		assertTrue(repository.existsByIdAndRecipientId(alices.getId(), alice.getId()));
		assertFalse(repository.existsByIdAndRecipientId(alices.getId(), bob.getId()));
	}
}
