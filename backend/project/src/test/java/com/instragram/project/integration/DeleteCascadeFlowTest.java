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
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/**
 * What a delete really removes, counted row by row after the HTTP call.
 *
 * <p>
 * <b>Why the whole stack.</b> Deletes here run through three mechanisms at once: the services'
 * explicit notification cleanup ({@code NotificationService.deleteAllFor*}), JPA cascades
 * ({@code CascadeType.ALL} on {@code AppUser} and {@code Post} collections) and the database's
 * {@code ON DELETE CASCADE} ({@code @OnDelete} on every child FK). Notifications have no FK to the
 * post, comment or reply they are about (just {@code entity_id} plus a type), so only the explicit
 * cleanup reaches them, and it must run <i>before</i> the row it looks up is gone.
 * {@code NotificationRepositoryTest} proves the cleanup queries and the hazard; the service tests
 * prove the call order on mocks. Only here do all three run together in the real order.
 *
 * <p>
 * Arranged with fixtures, acted over HTTP, asserted with {@link #jdbc} counts, because a 204 says
 * nothing about which rows went.
 *
 * <p>
 * <b>A tree</b> ({@link #givenTree}) is one post of alice's with an image, bob's comment on it,
 * alice's reply to that comment, a like on each of the three, bob's save, and the five
 * notifications the services would have created for them. Two trees sit side by side, so every
 * test also checks that the untouched one is complete. {@code RESTART IDENTITY} makes the first
 * tree's post, comment and reply all id 1, so a cleanup that ignored the notification type would
 * also hit rows of the other kinds.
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
	 * Deleting a post takes its image, comments, replies, the likes on all three, the saves and
	 * every notification about any of them, and leaves the other post's identical set alone.
	 * Catches a cleanup that misses one notification kind (a COMMENT_LIKE pointing at a deleted
	 * comment would open a dead link), and one that runs after the delete, when its subquery for
	 * the post's comments and replies would already find nothing.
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
		      () -> assertThat(
		            count("SELECT count(*) FROM post_images WHERE post_id = ?", doomed.post().getId())).isZero(),
		      () -> assertThat(
		            count("SELECT count(*) FROM post_likes WHERE post_id = ?", doomed.post().getId())).isZero(),
		      () -> assertThat(
		            count("SELECT count(*) FROM post_saves WHERE post_id = ?", doomed.post().getId())).isZero(),
		      commentAndBelowGone(doomed), //
		      () -> assertThat(notificationsAbout(doomed)).isZero());
		assertTreeIntact(kept);
	}

	/**
	 * Deleting a comment takes its replies, the likes on both and their notifications, including
	 * the REPLY and REPLY_LIKE ones, while the post, its like, save and POST_LIKE notification stay.
	 *
	 * <p>
	 * <b>The ordering this protects.</b> {@code CommentService.deleteCommentByPostOrCommentOwner}
	 * calls {@code deleteAllForComment} before {@code deleteById}. The cleanup finds the reply
	 * notifications through a subquery on {@code comment_reply}; once the comment row is deleted the
	 * database cascade empties that table for it, and the subquery finds nothing.
	 * {@code NotificationRepositoryTest} shows the hazard with the query alone; this is the real
	 * flow avoiding it.
	 *
	 * <p>
	 * Swapping the two lines alone would not fail today: {@code deleteById} is a deferred
	 * {@code em.remove}, and the JPQL cleanup only auto-flushes pending changes to the tables it
	 * queries ({@code notification}, {@code comment_reply}), not the pending {@code comment} delete,
	 * so the cleanup's SQL still runs first. Anything that sends the delete to the database first
	 * (a {@code flush()}, a bulk {@code DELETE} query) leaves the REPLY and REPLY_LIKE
	 * notifications behind and fails here.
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
		                                                                                                                  .isEqualTo(
		                                                                                                                        1),
		      () -> assertThat(notificationsAbout(doomed)).as("POST_LIKE, COMMENT, COMMENT_LIKE left").isEqualTo(3));
		assertTreeIntact(kept);
	}

	/**
	 * Deleting alice's account takes everything that is hers: posts (with what hangs off them),
	 * her save of someone else's post, follows and requests in both directions, recent
	 * searches, the profile picture, and every notification she sent or received. Other users' own
	 * content stays: bob's post, carol's comment on it, carol's follow of bob and the notification
	 * bob got for it. Catches a cascade gap (a leftover row with a dangling FK would fail the delete,
	 * or survive with {@code @OnDelete} missing) and an over-eager one that took bob's post along
	 * with alice's save of it.
	 *
	 * <p>
	 * <b>Why the whole stack.</b> {@code AppUserServiceTest} only sees {@code repository.delete}
	 * called. Whether that removal works depends on JPA cascading through {@code AppUser.posts},
	 * {@code comments} and {@code likes} plus the database cascades for everything else, and only a
	 * real delete shows the two cooperate. alice has no like or comment on someone else's post here:
	 * with her own commented post, either one currently fails the whole delete (B52, see the
	 * disabled test below).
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
		                  a, a)).as("requests").isZero(),
		      () -> assertThat(count("SELECT count(*) FROM recent_searches WHERE app_user_id = ?", a)).as("searches")
		                                                                                              .isZero(),
		      () -> assertThat(count("SELECT count(*) FROM profile_pictures WHERE app_user_id = ?", a)).as("picture")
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
	 * alice owns a post that others commented on and has commented on bob's post herself, the
	 * normal state of any active account. Deleting it must still answer 204 and remove her
	 * comment on bob's post. It answers 500: during the flush Hibernate's
	 * {@code TransientObjectException} ("persistent instance references an unsaved transient
	 * instance of AppUser") aborts the delete, so the account cannot be deleted at all. A like on
	 * bob's post instead of the comment fails the same way. Either part alone (only the post with
	 * comments, or only the comment on bob's post) deletes fine.
	 */
	@Test
	@Disabled("B52: deleting an account that owns a commented post and liked or commented elsewhere fails with 500")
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
	 * Notifications between two other users about content under alice's post must go with her
	 * account, as they do when she deletes the post itself: carol liked bob's comment on alice's
	 * post, so bob has a COMMENT_LIKE from carol pointing at that comment. Deleting alice's account
	 * removes the post, the comment and the like through the cascades, but not that notification,
	 * because neither its sender nor its recipient is alice and it has no FK to the comment. bob is
	 * left with a notification that opens a comment that no longer exists.
	 */
	@Test
	@Disabled("B51: account deletion leaves notifications between other users about content under its posts")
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
		      () -> assertThat(count("SELECT count(*) FROM post_images WHERE post_id = ?", t.post().getId())).isEqualTo(
		            1),
		      () -> assertThat(count("SELECT count(*) FROM post_likes WHERE post_id = ?", t.post().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM post_saves WHERE post_id = ?", t.post().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment WHERE id = ?", t.comment().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment_likes WHERE comment_id = ?", t.comment().getId()))
		                                                                                                             .isEqualTo(
		                                                                                                                   1),
		      () -> assertThat(count("SELECT count(*) FROM comment_reply WHERE id = ?", t.reply().getId())).isEqualTo(1),
		      () -> assertThat(count("SELECT count(*) FROM comment_reply_likes WHERE comment_reply_id = ?",
		            t.reply().getId()))
		                               .isEqualTo(1),
		      () -> assertThat(notificationsAbout(t)).isEqualTo(5));
	}
}
