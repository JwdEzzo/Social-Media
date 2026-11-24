package com.instragram.project.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.Post;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The like, save and follow toggles as a user clicks them: the count, the "is it mine" flag, the
 * tab, and the notification each click creates or removes.
 *
 * <p>
 * <b>Why the whole stack.</b> Each toggle creates a notification on one path and deletes it on
 * the other, and the two calls take their arguments separately ({@code createNotification(owner,
 * liker, type, id)} versus {@code deleteEntityNotification(ownerId, likerId, type, id)}). The
 * service tests verify each call against a mock, so a mismatch between them (another recipient,
 * type or entity id on the delete) passes both and leaves the notification behind for good. Only
 * real rows show that the unlike removes exactly the row the like created. The repository tests
 * cover {@code insertIfAbsent} and the derived deletes on their own.
 *
 * <p>
 * Cast: alice owns the post (public account), carol commented on it, dave replied to carol, and
 * bob does the clicking. Every toggle returns 204 ({@code ResponseEntity.noContent()} in each
 * toggle controller). A toggle has no "like" or "unlike" body, so a double-submit is just a
 * second toggle.
 */
class InteractionFlowTest extends IntegrationTestBase {

	private static final String API = "/api/instagram";

	private AppUser alice;
	private AppUser bob;
	private AppUser carol;
	private AppUser dave;
	private Post post;

	@BeforeEach
	void cast() {
		alice = givenUser("alice001");
		bob = givenUser("bob00001");
		carol = givenUser("carol001");
		dave = givenUser("dave0001");
		post = givenPost(alice, "a lake at dawn");
	}

	/**
	 * bob likes alice's post, clicks again, then clicks a third time. First click: count 1,
	 * is-liked true, the post in his liked tab, one {@code POST_LIKE} for alice pointing at the
	 * post. Second click: back to 0 with the notification gone (the double-submit case: toggle
	 * semantics, not 409 or 500). Third click: count 1 again and still exactly <b>one</b>
	 * notification. Catches an unlike whose delete misses the notification (the third step would
	 * leave two), and a like that skips the notification.
	 *
	 * <p>
	 * The DB checks follow the HTTP ones because no endpoint bob can call shows alice's
	 * notifications, and {@code entity_id} is what the frontend links to the post.
	 */
	@Test
	void postLike_clickedThreeTimes_endsLikedWithOneNotification() throws Exception {
		int postId = post.getId().intValue();

		// step: like
		toggle(bob, "/post-likes/post/" + postId).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, API + "/post-likes/post/" + postId + "/like-count")).andExpect(content().string("1"));
		mvc.perform(getAs(bob, API + "/post-likes/post/" + postId + "/is-liked")).andExpect(content().string("true"));
		mvc.perform(getAs(bob, API + "/posts/liked-by-me")).andExpect(jsonPath("$.content[*].id").value(hasItem(postId)));
		assertThat(count("""
		      SELECT count(*) FROM notification
		      WHERE recipient_id = ? AND sender_id = ? AND notification_type = 'POST_LIKE' AND entity_id = ?
		      """, alice.getId(), bob.getId(), post.getId())).isEqualTo(1);

		// step: second click without an unlike in between = unlike
		toggle(bob, "/post-likes/post/" + postId).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, API + "/post-likes/post/" + postId + "/like-count")).andExpect(content().string("0"));
		mvc.perform(getAs(bob, API + "/post-likes/post/" + postId + "/is-liked")).andExpect(content().string("false"));
		mvc.perform(getAs(bob, API + "/posts/liked-by-me")).andExpect(jsonPath("$.content").value(empty()));
		assertThat(notifications(alice, bob, "POST_LIKE")).isZero();

		// step: like again
		toggle(bob, "/post-likes/post/" + postId).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, API + "/post-likes/post/" + postId + "/like-count")).andExpect(content().string("1"));
		assertThat(notifications(alice, bob, "POST_LIKE")).isEqualTo(1);
	}

	/**
	 * bob likes carol's comment on alice's post: carol gets the {@code COMMENT_LIKE}, alice (the
	 * post owner) gets nothing; unliking removes it. Catches a like notification sent to the post
	 * owner, and an unlike that looks for the notification under a different recipient than the
	 * like used (the row would stay).
	 */
	@Test
	void commentLike_notifiesTheCommentAuthor_andUnlikeRemovesIt() throws Exception {
		Comment comment = givenComment(carol, post, "beautiful");
		String likeCount = API + "/comment-likes/comment/" + comment.getId() + "/like-count";

		// step: like
		toggle(bob, "/comment-likes/comment/" + comment.getId()).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, likeCount)).andExpect(content().string("1"));
		mvc.perform(getAs(bob, API + "/comment-likes/comment/" + comment.getId() + "/is-liked"))
		      .andExpect(content().string("true"));
		assertThat(notifications(carol, bob, "COMMENT_LIKE")).isEqualTo(1);
		assertThat(notifications(alice, bob, "COMMENT_LIKE")).isZero();

		// step: unlike
		toggle(bob, "/comment-likes/comment/" + comment.getId()).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, likeCount)).andExpect(content().string("0"));
		assertThat(count("SELECT count(*) FROM notification")).isZero();
	}

	/**
	 * bob likes dave's reply to carol's comment: dave gets the {@code REPLY_LIKE}, not carol (the
	 * comment author) or alice (the post owner); unliking removes it. Same bug class as the comment
	 * like, one level down, where there are two wrong recipients to pick from.
	 */
	@Test
	void replyLike_notifiesTheReplyAuthor_andUnlikeRemovesIt() throws Exception {
		CommentReply reply = givenReply(dave, givenComment(carol, post, "beautiful"), "agreed");
		String likeCount = API + "/comment-reply-likes/comment-reply/" + reply.getId() + "/like-count";

		// step: like
		toggle(bob, "/comment-reply-likes/comment-reply/" + reply.getId()).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, likeCount)).andExpect(content().string("1"));
		mvc.perform(getAs(bob, API + "/comment-reply-likes/comment-reply/" + reply.getId() + "/is-liked"))
		      .andExpect(content().string("true"));
		assertThat(notifications(dave, bob, "REPLY_LIKE")).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM notification")).isEqualTo(1);

		// step: unlike
		toggle(bob, "/comment-reply-likes/comment-reply/" + reply.getId()).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, likeCount)).andExpect(content().string("0"));
		assertThat(count("SELECT count(*) FROM notification")).isZero();
	}

	/**
	 * alice likes her own post and her own comment: both count, and no notification is created.
	 * Catches a self-like that notifies (a "you liked your post" bell entry). Designed in
	 * {@code NotificationService.createNotification}, which returns early when recipient and sender
	 * are the same user; every like service goes through it.
	 */
	@Test
	void likingOwnContent_counts_butSendsNoNotification() throws Exception {
		Comment comment = givenComment(alice, post, "my own words");

		toggle(alice, "/post-likes/post/" + post.getId()).andExpect(status().isNoContent());
		toggle(alice, "/comment-likes/comment/" + comment.getId()).andExpect(status().isNoContent());

		mvc.perform(getAs(alice, API + "/post-likes/post/" + post.getId() + "/like-count"))
		      .andExpect(content().string("1"));
		mvc.perform(getAs(alice, API + "/comment-likes/comment/" + comment.getId() + "/like-count"))
		      .andExpect(content().string("1"));
		assertThat(count("SELECT count(*) FROM notification")).isZero();
	}

	/**
	 * bob saves alice's post and unsaves it: the save count, is-saved and his saved tab follow
	 * each click, and no notification is ever created (there is no save type in
	 * {@code NotificationType}). Catches an unsave that leaves the row (the tab would keep the
	 * post) and a toggle that saves twice instead of unsaving.
	 */
	@Test
	void saveToggle_drivesTheSavedTab_andNeverNotifies() throws Exception {
		int postId = post.getId().intValue();

		// step: save
		toggle(bob, "/post-saves/post/" + postId).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, API + "/post-saves/post/" + postId + "/save-count")).andExpect(content().string("1"));
		mvc.perform(getAs(bob, API + "/post-saves/post/" + postId + "/is-saved")).andExpect(content().string("true"));
		mvc.perform(getAs(bob, API + "/posts/saved-by-me")).andExpect(jsonPath("$.content[*].id").value(hasItem(postId)));

		// step: unsave
		toggle(bob, "/post-saves/post/" + postId).andExpect(status().isNoContent());
		mvc.perform(getAs(bob, API + "/post-saves/post/" + postId + "/save-count")).andExpect(content().string("0"));
		mvc.perform(getAs(bob, API + "/post-saves/post/" + postId + "/is-saved")).andExpect(content().string("false"));
		mvc.perform(getAs(bob, API + "/posts/saved-by-me")).andExpect(jsonPath("$.content").value(empty()));

		assertThat(count("SELECT count(*) FROM notification")).isZero();
	}

	/**
	 * bob follows public alice, then clicks again: the first click follows at once (no request),
	 * both counts move, and alice gets a {@code FOLLOW}; the second unfollows, both counts go back
	 * and the notification is removed. Catches a public account treated as private (a request
	 * instead of a follow), and an unfollow that leaves "bob started following you" in alice's
	 * bell. The {@code follow_requests} check is the part no follow endpoint shows bob.
	 */
	@Test
	void followPublicAccount_followsAndNotifies_andUnfollowUndoesBoth() throws Exception {
		// step: follow
		toggle(bob, "/follows/following/alice001").andExpect(status().isNoContent());
		mvc.perform(getAs(bob, API + "/follows/already-follows/alice001")).andExpect(content().string("true"));
		mvc.perform(getAs(bob, API + "/follows/user/alice001/follower-count")).andExpect(content().string("1"));
		mvc.perform(getAs(bob, API + "/follows/user/bob00001/following-count")).andExpect(content().string("1"));
		assertThat(notifications(alice, bob, "FOLLOW")).isEqualTo(1);
		assertThat(count("SELECT count(*) FROM follow_requests")).isZero();

		// step: unfollow
		toggle(bob, "/follows/following/alice001").andExpect(status().isNoContent());
		mvc.perform(getAs(bob, API + "/follows/already-follows/alice001")).andExpect(content().string("false"));
		mvc.perform(getAs(bob, API + "/follows/user/alice001/follower-count")).andExpect(content().string("0"));
		mvc.perform(getAs(bob, API + "/follows/user/bob00001/following-count")).andExpect(content().string("0"));
		assertThat(count("SELECT count(*) FROM notification")).isZero();
	}

	/** A toggle POST to {@code API + path} as {@code user}. */
	private ResultActions toggle(AppUser user, String path) throws Exception {
		return mvc.perform(post(API + path).header(HttpHeaders.AUTHORIZATION, bearer(user)));
	}
}
