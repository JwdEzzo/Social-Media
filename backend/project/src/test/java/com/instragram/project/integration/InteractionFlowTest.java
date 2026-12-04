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
 * The like, save and follow toggles as a user clicks them. Create and delete take their
 * notification arguments separately, so a mismatch passes both mocked service tests; only real
 * rows show the unlike removes exactly the row the like created.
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
	 * Like, unlike, like again: count, flag and liked tab follow each click, and alice ends with
	 * exactly one {@code POST_LIKE}. Catches an unlike that misses the notification (two at the
	 * end).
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
	 * bob likes carol's comment on alice's post: carol gets the {@code COMMENT_LIKE}, alice gets
	 * nothing, and unliking removes it. Catches the wrong recipient on either side.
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
	 * alice likes her own post and comment: both count, and no notification is created. Catches a
	 * "you liked your post" bell entry.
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
	 * bob saves and unsaves: count, flag and saved tab follow each click, and no notification is
	 * ever created. Catches an unsave that leaves the row.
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
	 * bob follows public alice at once (no request) and she gets a {@code FOLLOW}; the second click
	 * unfollows and removes it. Catches a public account treated as private.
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
