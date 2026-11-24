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
 * The notification bell as its owner sees it: the unread badge, the latest-3 dropdown, and
 * marking one or all as read, plus what another user can't touch.
 *
 * <p>
 * <b>Why the whole stack.</b> {@code NotificationServiceTest} checks ownership with ids passed
 * in by hand. Here the recipient id comes from where it really does: the controller resolves the
 * token's username to an id ({@code getAuthenticatedUserId}) and passes it as both recipient and
 * requester. That is what keeps bob out of alice's bell, and only a real token and a real user row
 * exercise it. The notifications are created by real like toggles, one request each, so each gets
 * its own {@code created_at} from {@code @PrePersist}, which latest-3 sorts by.
 *
 * <p>
 * Read state is checked through {@code /unread-count} and the {@code is_read} column, not the
 * response's read flag: its JSON name is B50 ({@code NotificationControllerTest} pins that).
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
	 * bob tries to mark alice's notification as read and gets 403; it stays unread. alice marks it
	 * and her badge drops to 0. Catches an ownership check against the wrong id (bob would clear
	 * alice's badge) and a mark-as-read that doesn't persist.
	 *
	 * <p>
	 * Designed status: 403 "You do not have permission to access these notifications." from
	 * {@code NotificationService.markAsRead}, whose single {@code existsByIdAndRecipientId} query
	 * answers "not yours" and "doesn't exist" alike, so ids can't be probed. The {@code is_read}
	 * check after bob's 403 is what the response can't show: that nothing was written before the
	 * refusal.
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
	 * Four users like alice's post one after another: latest-3 is the newest three, newest first
	 * (erin, dave, carol), and bob's oldest one is left out of the dropdown but still counts in the
	 * badge. Catches an ascending sort, a missing limit, and a dropdown that pages by id instead of
	 * time.
	 *
	 * <p>
	 * The distinct {@code created_at} check runs first so that, if the order assertion fails, it
	 * is clear the timestamps really differ: each like is its own request and transaction, and
	 * {@code @PrePersist} stamps {@code LocalDateTime.now()} per insert.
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
