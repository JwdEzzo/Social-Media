package com.instragram.project.integration;

import static com.instragram.project.enums.NotificationType.COMMENT;
import static com.instragram.project.enums.NotificationType.COMMENT_LIKE;
import static com.instragram.project.enums.NotificationType.FOLLOW;
import static com.instragram.project.enums.NotificationType.FOLLOW_REQUEST_SENT;
import static com.instragram.project.enums.NotificationType.POST_LIKE;
import static com.instragram.project.enums.NotificationType.REPLY;
import static com.instragram.project.enums.NotificationType.REPLY_LIKE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.Post;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/**
 * What a delete really removes, counted row by row. Notifications have no FK to the content they
 * point at, so only the services' explicit cleanup reaches them, and it must run before the row
 * it looks up is gone. Two identical trees per test; the untouched one must stay complete.
 */
class DeleteCascadeFlowTest extends IntegrationTestBase {

	private static final String API = "/api/instagram";

	private AppUser alice;
	private AppUser bob;
	private AppUser carol;

	record PostTree(Post post, Comment comment, CommentReply reply) {
	}

	@BeforeEach
	void cast() {
		alice = givenUser("alice001");
		bob = givenUser("bob00001");
		carol = givenUser("carol001");
	}

	/**
	 * Deleting a post takes its whole tree, every notification included, and leaves the other tree
	 * alone. Catches a cleanup that misses one notification kind, or runs after the delete, when its
	 * subquery would find nothing.
	 */
	@Test
	void deletingAPost_removesEverythingUnderIt_andNothingElse() throws Exception {
		PostTree doomed = givenTree("doomed");
		PostTree kept = givenTree("kept");

		mvc.perform(
		      delete(API + "/posts/delete/" + doomed.post().getId()).header(HttpHeaders.AUTHORIZATION, bearer(alice)))
		      .andExpect(status().isNoContent());

		assertAll(
		      () -> assertThat(count("SELECT count(*) FROM posts WHERE id = ?", doomed.post().getId())).isZero(),
		      () -> assertThat(storedObjectExists(doomed.post().getImageKey())).as("image object").isFalse(),
		      () -> assertThat(
		            count("SELECT count(*) FROM post_likes WHERE post_id = ?", doomed.post().getId())).isZero(),
		      () -> assertThat(
		            count("SELECT count(*) FROM post_saves WHERE post_id = ?", doomed.post().getId())).isZero(),
		      commentAndBelowGone(doomed), //
		      () -> assertThat(notificationsAbout(doomed)).isZero());
		assertTreeIntact(kept);
	}

	/**
	 * Deleting a comment takes its replies, their likes and notifications; the post side stays. The
	 * cleanup's subquery on comment_reply must run before the DB cascade empties it. Swapping the
	 * two service calls alone still passes ({@code deleteById} is deferred); adding a flush() fails.
	 */
	@Test
	void deletingAComment_removesItsRepliesLikesAndTheirNotifications() throws Exception {
		PostTree doomed = givenTree("doomed");
		PostTree kept = givenTree("kept");

		mvc.perform(delete(API + "/comments/delete-comment/" + doomed.comment().getId()).header(HttpHeaders.AUTHORIZATION,
		      bearer(bob)))
		      .andExpect(status().isNoContent());

		assertAll(commentAndBelowGone(doomed),
		      () -> assertThat(count(
		            "SELECT count(*) FROM notification WHERE notification_type IN ('COMMENT', 'COMMENT_LIKE', 'REPLY', 'REPLY_LIKE') AND entity_id IN (?, ?)",
		            doomed.comment().getId(), doomed.reply().getId())).as("comment and reply notifications").isZero(),
		      () -> assertThat(count("SELECT count(*) FROM posts WHERE id = ?", doomed.post().getId())).isEqualTo(1),
		      () -> assertThat(
		            count("SELECT count(*) FROM post_likes WHERE post_id = ?", doomed.post().getId())).isEqualTo(1),
		      () -> assertThat(
		            count("SELECT count(*) FROM post_saves WHERE post_id = ?", doomed.post().getId())).isEqualTo(1),
		      () -> assertThat(notificationsAbout(doomed)).as("only the POST_LIKE one left").isEqualTo(1));
		assertTreeIntact(kept);
	}

	/**
	 * Deleting a reply takes only its like and its REPLY and REPLY_LIKE notifications; the comment
	 * above it, the comment's like and their notifications stay. Catches a reply delete that reuses
	 * the comment cleanup (it would wipe the comment's notifications too) or skips the cleanup.
	 */
	@Test
	void deletingAReply_removesOnlyItsLikeAndNotifications() throws Exception {
		PostTree doomed = givenTree("doomed");
		PostTree kept = givenTree("kept");

		mvc.perform(delete(API + "/comment-replies/delete-reply/" + doomed.reply().getId()).header(
		      HttpHeaders.AUTHORIZATION, bearer(alice)))
		      .andExpect(status().isNoContent());

		assertAll(
		      () -> assertThat(count("SELECT count(*) FROM comment_reply WHERE id = ?", doomed.reply().getId())).isZero(),
		      () -> assertThat(count("SELECT count(*) FROM comment_reply_likes WHERE comment_reply_id = ?",
		            doomed.reply().getId())).isZero(),
		      () -> assertThat(count("SELECT count(*) FROM comment WHERE id = ?", doomed.comment().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment_likes WHERE comment_id = ?", doomed.comment().getId()))
		            .isEqualTo(1),
		      () -> assertThat(notificationsAbout(doomed)).as("POST_LIKE, COMMENT, COMMENT_LIKE left").isEqualTo(3));
		assertTreeIntact(kept);
	}

	/**
	 * Deleting alice's account takes everything of hers (posts and their trees, her saves, follows,
	 * requests, searches, notifications) and leaves other users' content. The service does
	 * one bulk DELETE, so this is where a missing {@code ON DELETE CASCADE} shows.
	 */
	@Test
	void deletingAnAccount_removesAllItsRows_andKeepsOtherUsersContent() throws Exception {
		AppUser dave = givenPrivateUser("dave0001");
		givenTree("alice's post");
		givenProfilePicture(alice, new byte[]{1, 2, 3}, "image/png");
		givenRecentSearch(alice, "lake");
		Post bobsPost = givenPost(bob, "bob's own");
		givenPostSave(alice, bobsPost);
		givenFollow(alice, bob);
		givenNotification(bob, alice, FOLLOW, null);
		givenFollow(bob, alice);
		givenNotification(alice, bob, FOLLOW, null);
		givenPendingRequest(alice, dave);
		givenNotification(dave, alice, FOLLOW_REQUEST_SENT, null);
		Comment carolsComment = givenComment(carol, bobsPost, "from carol");
		givenNotification(bob, carol, COMMENT, carolsComment.getId());
		givenFollow(carol, bob);

		mvc.perform(delete(API + "/users/username/alice001").header(HttpHeaders.AUTHORIZATION, bearer(alice))
		      .contentType(MediaType.APPLICATION_JSON)
		      .content("""
		            {"password": "password123"}
		            """))
		      .andExpect(status().isNoContent());

		Long a = alice.getId();
		assertAll(() -> assertThat(count("SELECT count(*) FROM app_users WHERE id = ?", a)).isZero(),
		      () -> assertThat(count("SELECT count(*) FROM posts WHERE app_user_id = ?", a)).as("posts").isZero(),
		      () -> assertThat(count("SELECT count(*) FROM comment WHERE app_user_id = ?", a)).as("comments").isZero(),
		      () -> assertThat(count("SELECT count(*) FROM comment_reply WHERE app_user_id = ?", a)).as("replies")
		            .isZero(),
		      () -> assertThat(count("SELECT count(*) FROM post_likes WHERE app_user_id = ?", a)).as("likes").isZero(),
		      () -> assertThat(count("SELECT count(*) FROM post_saves WHERE app_user_id = ?", a)).as("saves").isZero(),
		      () -> assertThat(count("SELECT count(*) FROM follows WHERE follower_id = ? OR following_id = ?", a, a))
		            .as("follows")
		            .isZero(),
		      () -> assertThat(
		            count("SELECT count(*) FROM follow_requests WHERE requester_user_id = ? OR receiver_user_id = ?",
		                  a, a))
		            .as("requests")
		            .isZero(),
		      () -> assertThat(count("SELECT count(*) FROM recent_searches WHERE app_user_id = ?", a)).as("searches")
		            .isZero(),
		      () -> assertThat(count("SELECT count(*) FROM notification WHERE sender_id = ? OR recipient_id = ?", a, a))
		            .as("notifications sent or received")
		            .isZero(),
		      // other users' own content
		      () -> assertThat(count("SELECT count(*) FROM posts WHERE id = ?", bobsPost.getId())).as("bob's post")
		            .isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment WHERE id = ?", carolsComment.getId())).as(
		            "carol's comment")
		            .isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM follows WHERE follower_id = ?", carol.getId())).as(
		            "carol's follow")
		            .isEqualTo(1),
		      () -> assertThat(notifications(bob, carol, "COMMENT")).as("bob's notification from carol").isEqualTo(1));
	}

	/**
	 * Deleting alice's account deletes every object she owns once the delete commits (her post
	 * images and her avatar) and leaves bob's. Catches keys read after the bulk delete (the posts
	 * are gone by then, so nothing would be collected) and a forgotten avatar.
	 */
	@Test
	void deletingAnAccount_removesAllItsImageObjects_andKeepsOtherUsers() throws Exception {
		String alicesFirst = givenPostImage(givenPost(alice, "one"), new byte[]{1}, "image/png");
		String alicesSecond = givenPostImage(givenPost(alice, "two"), new byte[]{2}, "image/png");
		String alicesAvatar = givenProfilePicture(alice, new byte[]{3}, "image/png");
		String bobsImage = givenPostImage(givenPost(bob, "bob's"), new byte[]{4}, "image/png");

		mvc.perform(delete(API + "/users/username/alice001").header(HttpHeaders.AUTHORIZATION, bearer(alice))
		      .contentType(MediaType.APPLICATION_JSON)
		      .content("""
		            {"password": "password123"}
		            """))
		      .andExpect(status().isNoContent());

		assertAll(() -> assertThat(storedObjectExists(alicesFirst)).as("alice's first post image").isFalse(),
		      () -> assertThat(storedObjectExists(alicesSecond)).as("alice's second post image").isFalse(),
		      () -> assertThat(storedObjectExists(alicesAvatar)).as("alice's avatar").isFalse(),
		      () -> assertThat(storedObjectExists(bobsImage)).as("bob's post image").isTrue());
	}

	/**
	 * An active account (others commented on her post, she on bob's) still deletes with 204, and her
	 * comment on bob's post goes. Don't switch to {@code em.remove(alice)}: its flush reaches her
	 * removed comment through bob's managed post and throws {@code TransientObjectException}.
	 */
	@Test
	void deletingAnAccount_withACommentOnSomeoneElsesPost_succeeds() throws Exception {
		givenTree("alice's post");
		Post bobsPost = givenPost(bob, "bob's own");
		Comment alicesComment = givenComment(alice, bobsPost, "from alice");

		mvc.perform(delete(API + "/users/username/alice001").header(HttpHeaders.AUTHORIZATION, bearer(alice))
		      .contentType(MediaType.APPLICATION_JSON)
		      .content("""
		            {"password": "password123"}
		            """))
		      .andExpect(status().isNoContent());

		assertThat(count("SELECT count(*) FROM comment WHERE id = ?", alicesComment.getId())).isZero();
		assertThat(count("SELECT count(*) FROM posts WHERE id = ?", bobsPost.getId())).isEqualTo(1);
	}

	/**
	 * carol liked bob's comment on alice's post. Deleting alice's account must remove bob's
	 * COMMENT_LIKE too: neither party is alice and it has no FK, so the cascades can't reach it.
	 */
	@Test
	void deletingAnAccount_alsoRemovesOtherUsersNotificationsAboutContentUnderItsPosts() throws Exception {
		PostTree thread = givenTree("alice's post");
		assertThat(notifications(bob, carol, "COMMENT_LIKE")).isEqualTo(1);

		mvc.perform(delete(API + "/users/username/alice001").header(HttpHeaders.AUTHORIZATION, bearer(alice))
		      .contentType(MediaType.APPLICATION_JSON)
		      .content("""
		            {"password": "password123"}
		            """))
		      .andExpect(status().isNoContent());

		assertThat(count("SELECT count(*) FROM comment WHERE id = ?", thread.comment().getId())).isZero();
		assertThat(notifications(bob, carol, "COMMENT_LIKE")).isZero();
	}

	/**
	 * The same gap under alice's comment on bob's post: carol liked dave's reply to it, so dave's
	 * REPLY_LIKE must go. Control: a REPLY_LIKE under bob's own comment has nothing to do with alice
	 * and stays.
	 */
	@Test
	void deletingAnAccount_alsoRemovesNotificationsAboutRepliesUnderItsCommentsElsewhere() throws Exception {
		AppUser dave = givenUser("dave0001");
		Post bobsPost = givenPost(bob, "bob's own");
		Comment alicesComment = givenComment(alice, bobsPost, "from alice");
		CommentReply davesReply = givenReply(dave, alicesComment, "from dave");
		givenReplyLike(carol, davesReply);
		givenNotification(dave, carol, REPLY_LIKE, davesReply.getId());
		Comment bobsComment = givenComment(bob, bobsPost, "from bob");
		CommentReply carolsReply = givenReply(carol, bobsComment, "from carol");
		givenReplyLike(dave, carolsReply);
		givenNotification(carol, dave, REPLY_LIKE, carolsReply.getId());

		mvc.perform(delete(API + "/users/username/alice001").header(HttpHeaders.AUTHORIZATION, bearer(alice))
		      .contentType(MediaType.APPLICATION_JSON)
		      .content("""
		            {"password": "password123"}
		            """))
		      .andExpect(status().isNoContent());

		assertAll(
		      () -> assertThat(count("SELECT count(*) FROM comment_reply WHERE id = ?", davesReply.getId())).as(
		            "dave's reply")
		            .isZero(),
		      () -> assertThat(notifications(dave, carol, "REPLY_LIKE")).as("dave's REPLY_LIKE from carol").isZero(),
		      () -> assertThat(notifications(carol, dave, "REPLY_LIKE")).as("carol's REPLY_LIKE from dave")
		            .isEqualTo(1));
	}

	/**
	 * One post of alice's with its whole tree; see the class Javadoc. The notifications mirror what
	 * the services create: recipient the content owner, sender the actor, entity the liked or
	 * written item.
	 */
	private PostTree givenTree(String description) {
		Post post = givenPost(alice, description);
		givenPostImage(post, new byte[]{1, 2, 3}, "image/png");
		Comment comment = givenComment(bob, post, "nice");
		CommentReply reply = givenReply(alice, comment, "thanks");
		givenPostLike(bob, post);
		givenPostSave(bob, post);
		givenCommentLike(carol, comment);
		givenReplyLike(bob, reply);
		givenNotification(alice, bob, POST_LIKE, post.getId());
		givenNotification(alice, bob, COMMENT, comment.getId());
		givenNotification(bob, carol, COMMENT_LIKE, comment.getId());
		givenNotification(bob, alice, REPLY, reply.getId());
		givenNotification(alice, bob, REPLY_LIKE, reply.getId());
		return new PostTree(post, comment, reply);
	}

	/** The tree's notifications, matched by type and entity the way the cleanup queries do. */
	private long notificationsAbout(PostTree t) {
		return count("""
		      SELECT count(*) FROM notification
		      WHERE (notification_type = 'POST_LIKE' AND entity_id = ?)
		         OR (notification_type IN ('COMMENT', 'COMMENT_LIKE') AND entity_id = ?)
		         OR (notification_type IN ('REPLY', 'REPLY_LIKE') AND entity_id = ?)
		      """, t.post().getId(), t.comment().getId(), t.reply().getId());
	}

	private Executable commentAndBelowGone(PostTree t) {
		return () -> assertAll(
		      () -> assertThat(count("SELECT count(*) FROM comment WHERE id = ?", t.comment().getId())).as("comment")
		            .isZero(),
		      () -> assertThat(count("SELECT count(*) FROM comment_likes WHERE comment_id = ?", t.comment().getId()))
		            .as("comment like")
		            .isZero(),
		      () -> assertThat(count("SELECT count(*) FROM comment_reply WHERE id = ?", t.reply().getId())).as("reply")
		            .isZero(),
		      () -> assertThat(count("SELECT count(*) FROM comment_reply_likes WHERE comment_reply_id = ?",
		            t.reply().getId()))
		            .as("reply like")
		            .isZero());
	}

	private void assertTreeIntact(PostTree t) {
		assertAll("untouched tree", //
		      () -> assertThat(count("SELECT count(*) FROM posts WHERE id = ?", t.post().getId())).isEqualTo(1),
		      () -> assertThat(storedObjectExists(t.post().getImageKey())).as("image object").isTrue(),
		      () -> assertThat(count("SELECT count(*) FROM post_likes WHERE post_id = ?", t.post().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM post_saves WHERE post_id = ?", t.post().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment WHERE id = ?", t.comment().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment_likes WHERE comment_id = ?", t.comment().getId()))
		            .isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment_reply WHERE id = ?", t.reply().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment_reply_likes WHERE comment_reply_id = ?",
		            t.reply().getId()))
		            .isEqualTo(1),
		      () -> assertThat(notificationsAbout(t)).isEqualTo(5));
	}
}
