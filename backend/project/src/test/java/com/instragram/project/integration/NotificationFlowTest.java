package com.instragram.project.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

/**
 * The notification bell as its owner sees it: badge, latest-3 dropdown, mark as read. The
 * recipient id comes from the token, as in production, which is what keeps bob out of alice's
 * bell. Read state is checked via {@code /unread-count} and {@code is_read}, not the JSON flag.
 */
class NotificationFlowTest extends IntegrationTestBase {

	private static final String API = "/api/instagram";

	private AppUser alice;
	private AppUser bob;
	private Post post;

	@BeforeEach
	void cast() {
		alice = givenUser("alice001");
		bob = givenUser("bob00001");
		post = givenPost(alice, "a lake at dawn");
	}

	/**
	 * bob likes alice's post: alice's badge reads 1 and her dropdown shows bob's {@code POST_LIKE}
	 * pointing at the post; bob's own badge stays 0. Catches a notification addressed to the
	 * sender, and a dropdown that loses the sender or entity id the frontend links with.
	 */
	@Test
	void aLikeOnAlicesPost_showsInHerBadgeAndDropdown_notInBobs() throws Exception {
		like(bob, post);

		mvc.perform(getAs(alice, API + "/notifications/unread-count")).andExpect(content().string("1"));
		mvc.perform(getAs(alice, API + "/notifications/latest-3"))
		      .andExpect(jsonPath("$.length()").value(1))
		      .andExpect(jsonPath("$[0].sender.username").value("bob00001"))
		      .andExpect(jsonPath("$[0].notificationType").value("POST_LIKE"))
		      .andExpect(jsonPath("$[0].entityId").value(post.getId().intValue()));
		mvc.perform(getAs(bob, API + "/notifications/unread-count")).andExpect(content().string("0"));
	}

	/**
	 * bob can't mark alice's notification (403, still unread); alice can. Catches an ownership check
	 * on the wrong id. The 403 is the same for "not yours" and "missing", so ids can't be probed.
	 */
	@Test
	void markAsRead_clearsTheBadge_andOnlyTheRecipientMayDoIt() throws Exception {
		like(bob, post);
		long notificationId = latestNotificationId(alice);

		// step: bob tries alice's notification
		mvc.perform(put(API + "/notifications/mark-as-read/" + notificationId).header(HttpHeaders.AUTHORIZATION,
		      bearer(bob)))
		      .andExpect(status().isForbidden())
		      .andExpect(jsonPath("$.message").value("You do not have permission to access these notifications."));
		assertThat(isRead(notificationId)).isFalse();
		mvc.perform(getAs(alice, API + "/notifications/unread-count")).andExpect(content().string("1"));

		// step: alice marks it
		mvc.perform(put(API + "/notifications/mark-as-read/" + notificationId).header(HttpHeaders.AUTHORIZATION,
		      bearer(alice)))
		      .andExpect(status().isNoContent());
		mvc.perform(getAs(alice, API + "/notifications/unread-count")).andExpect(content().string("0"));
		assertThat(isRead(notificationId)).isTrue();
	}

	/**
	 * Four likes in turn: latest-3 is the newest three, newest first, and the oldest still counts in
	 * the badge. The distinct {@code created_at} check runs first so an order failure is not a tie.
	 */
	@Test
	void latest3_isTheNewestThree_ofFour() throws Exception {
		AppUser carol = givenUser("carol001");
		AppUser dave = givenUser("dave0001");
		AppUser erin = givenUser("erin0001");
		for (AppUser liker : new AppUser[]{bob, carol, dave, erin}) {
			like(liker, post);
		}
		assertThat(count("SELECT count(DISTINCT created_at) FROM notification")).isEqualTo(4);

		mvc.perform(getAs(alice, API + "/notifications/latest-3"))
		      .andExpect(jsonPath("$[*].sender.username").value(contains("erin0001", "dave0001", "carol001")));
		mvc.perform(getAs(alice, API + "/notifications/unread-count")).andExpect(content().string("4"));
	}

	/**
	 * alice and bob each have an unread notification (each liked the other's post). alice marks
	 * all as read: her badge is 0, bob's is still 1 and his row is still unread in the DB. Catches
	 * a mark-all that updates by something wider than the recipient.
	 */
	@Test
	void markAllAsRead_clearsOnlyTheCallersNotifications() throws Exception {
		like(bob, post);
		like(alice, givenPost(bob, "a forest"));
		long bobsNotificationId = latestNotificationId(bob);

		mvc.perform(put(API + "/notifications/mark-all-as-read").header(HttpHeaders.AUTHORIZATION, bearer(alice)))
		      .andExpect(status().isNoContent());

		mvc.perform(getAs(alice, API + "/notifications/unread-count")).andExpect(content().string("0"));
		mvc.perform(getAs(bob, API + "/notifications/unread-count")).andExpect(content().string("1"));
		assertThat(isRead(bobsNotificationId)).isFalse();
	}

	/** {@code liker} toggles a like on {@code post}, which notifies its owner. */
	private void like(AppUser liker, Post post) throws Exception {
		mvc.perform(post(API + "/post-likes/post/" + post.getId()).header(HttpHeaders.AUTHORIZATION, bearer(liker)))
		      .andExpect(status().isNoContent());
	}

	/** The id of the newest notification in {@code user}'s dropdown. */
	private long latestNotificationId(AppUser user) throws Exception {
		String body = mvc.perform(getAs(user, API + "/notifications/latest-3"))
		      .andExpect(status().isOk())
		      .andReturn()
		      .getResponse()
		      .getContentAsString();
		return ((Number) JsonPath.read(body, "$[0].id")).longValue();
	}

	private boolean isRead(long notificationId) {
		return jdbc.queryForObject("SELECT is_read FROM notification WHERE id = ?", Boolean.class, notificationId);
	}
}
