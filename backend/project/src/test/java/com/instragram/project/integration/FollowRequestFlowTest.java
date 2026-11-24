package com.instragram.project.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Follow requests to a private account from start to finish: request, accept, decline, cancel,
 * and who may do which.
 *
 * <p>
 * <b>Why the whole stack.</b> {@code FollowServiceTest} checks each branch with mocked
 * repositories, and {@code FollowRequestRepositoryTest} proves the partial unique index and
 * {@code insertPendingIfAbsent} on their own. Neither shows the steps chained through real
 * transactions: that an accept's follow row is what the next request's visibility check finds, or
 * that the notification a request created is the one its cancel removes.
 *
 * <p>
 * Every request is arranged over HTTP ({@code POST /follows/following/alice001} as carol), not
 * with a fixture, because the request and its notification are created together and the later
 * steps depend on both. Request ids are read from {@code /follows/pending-request/{target}}.
 */
class FollowRequestFlowTest extends IntegrationTestBase {

	private static final String API = "/api/instagram";

	private AppUser alice;
	private AppUser carol;
	private AppUser dave;

	@BeforeEach
	void cast() {
		alice = givenPrivateUser("alice001");
		carol = givenUser("carol001");
		dave = givenUser("dave0001");
	}

	/**
	 * Following a private account creates a pending request, not a follow: alice sees one
	 * incoming, carol one outgoing, no follow row exists, and alice gets a
	 * {@code FOLLOW_REQUEST_SENT} notification from carol. Catches a toggle that checks the status
	 * of the wrong user (it would follow at once) or forgets the notification. The DB checks follow
	 * because no endpoint carol can call shows the follow table or alice's notifications.
	 */
	@Test
	void followingPrivateAccount_createsRequestNotFollow_andNotifiesOwner() throws Exception {
		// step: carol clicks follow
		follow(carol, "alice001").andExpect(status().isNoContent());

		// step: both sides see the pending request
		mvc.perform(getAs(alice, API + "/follow-requests/incoming/count")).andExpect(content().string("1"));
		mvc.perform(getAs(carol, API + "/follow-requests/outgoing/count")).andExpect(content().string("1"));
		mvc.perform(getAs(alice, API + "/follow-requests/incoming"))
		   .andExpect(jsonPath("$.content[0].requesterUsername").value("carol001"))
		   .andExpect(jsonPath("$.content[0].status").value("PENDING"));
		mvc.perform(getAs(carol, API + "/follows/already-follows/alice001")).andExpect(content().string("false"));

		assertThat(count("SELECT count(*) FROM follows")).isZero();
		assertThat(notifications(alice, carol, "FOLLOW_REQUEST_SENT")).isEqualTo(1);
	}

	/**
	 * A second follow click while the request is pending is refused with 409 "You have already sent
	 * a follow request..." and leaves exactly one request and one notification. Catches a second
	 * PENDING row (the partial unique index would turn that into a 500) and a duplicate
	 * notification.
	 *
	 * <p>
	 * Designed status: {@code FollowService.toggleFollow} throws {@code AlreadyExistsException}
	 * when {@code insertPendingIfAbsent} inserts nothing, and the handler maps it to 409. The
	 * frontend shows "Requested" and sends a cancel instead, so a second POST only comes from a
	 * double-click or a stale page.
	 */
	@Test
	void secondFollowClickWhilePending_is409_andLeavesOneRequest() throws Exception {
		follow(carol, "alice001").andExpect(status().isNoContent());

		follow(carol, "alice001").andExpect(status().isConflict())
		                         .andExpect(jsonPath("$.message").value(
		                               "You have already sent a follow request to 'alice001'."));

		assertThat(count("SELECT count(*) FROM follow_requests")).isEqualTo(1);
		assertThat(notifications(alice, carol, "FOLLOW_REQUEST_SENT")).isEqualTo(1);
	}

	/**
	 * alice accepts: the follow exists, the request is no longer pending, her "request sent"
	 * notification is replaced by a {@code FOLLOW_REQUEST_ACCEPTED} one for carol, and carol can
	 * now open alice's post. Catches an accept that marks the request without inserting the follow
	 * (carol would stay locked out), or that leaves the stale request notification behind.
	 *
	 * <p>
	 * <b>Why the whole stack.</b> The service test sees {@code insertIfAbsent} called on a mock.
	 * Here the post by id is answered by {@code canView}'s {@code existsByFollowerAndFollowing}
	 * in a new transaction, so it only turns 200 if the accept's native insert really committed.
	 */
	@Test
	void accept_createsFollow_notifiesRequester_andOpensThePosts() throws Exception {
		Post post = givenPost(alice, "followers only");
		follow(carol, "alice001").andExpect(status().isNoContent());
		long requestId = pendingRequestId(carol, "alice001");

		// step: before the accept, carol is locked out
		mvc.perform(getAs(carol, API + "/posts/get-by-id/" + post.getId())).andExpect(status().isForbidden());

		// step: alice accepts
		mvc.perform(put(API + "/follow-requests/accept/" + requestId).header(HttpHeaders.AUTHORIZATION, bearer(alice)))
		   .andExpect(status().isNoContent());

		// step: carol follows and sees the post
		mvc.perform(getAs(carol, API + "/follows/already-follows/alice001")).andExpect(content().string("true"));
		mvc.perform(getAs(carol, API + "/follows/pending-request/alice001")).andExpect(content().string("0"));
		mvc.perform(getAs(alice, API + "/follow-requests/incoming/count")).andExpect(content().string("0"));
		mvc.perform(getAs(carol, API + "/posts/get-by-id/" + post.getId()))
		   .andExpect(status().isOk())
		   .andExpect(jsonPath("$.description").value("followers only"));

		assertThat(jdbc.queryForObject("SELECT status FROM follow_requests WHERE id = ?", String.class, requestId))
		                                                                                                           .isEqualTo(
		                                                                                                                 "ACCEPTED");
		assertThat(notifications(alice, carol, "FOLLOW_REQUEST_SENT")).isZero();
		assertThat(notifications(carol, alice, "FOLLOW_REQUEST_ACCEPTED")).isEqualTo(1);
	}

	/**
	 * After an accept, unfollowing hides the posts again, and following again starts a new request
	 * instead of re-following. Catches an unfollow that leaves the follow row (the posts would stay
	 * open) and a re-follow that treats the old ACCEPTED request as permission. The last step works
	 * only because {@code uq_pending_follow_request} is partial: the ACCEPTED row does not block a new
	 * PENDING one.
	 */
	@Test
	void unfollowAfterAccept_hidesPostsAgain_andAReFollowIsANewRequest() throws Exception {
		Post post = givenPost(alice, "followers only");
		follow(carol, "alice001").andExpect(status().isNoContent());
		mvc.perform(put(API + "/follow-requests/accept/" + pendingRequestId(carol, "alice001")).header(
		      HttpHeaders.AUTHORIZATION, bearer(alice)))
		   .andExpect(status().isNoContent());

		// step: unfollow (the same toggle endpoint)
		follow(carol, "alice001").andExpect(status().isNoContent());
		mvc.perform(getAs(carol, API + "/posts/get-by-id/" + post.getId())).andExpect(status().isForbidden());

		// step: following again is a new pending request
		follow(carol, "alice001").andExpect(status().isNoContent());
		mvc.perform(getAs(carol, API + "/follows/already-follows/alice001")).andExpect(content().string("false"));
		assertThat(pendingRequestId(carol, "alice001")).isPositive();
		assertThat(count("SELECT count(*) FROM follow_requests")).isEqualTo(2);
	}

	/**
	 * alice declines: no follow, the request is DECLINED, the "request sent" notification goes and
	 * carol is told nothing. carol may then ask again, which gives a fresh PENDING request next to
	 * the DECLINED one. Catches a decline that deletes the request (there would be no history) or
	 * notifies the requester, and a full unique index on the pair (the second ask would fail).
	 * The row checks follow because carol's view of a decline is deliberately the same as "no
	 * answer yet": nothing in her responses says it happened.
	 */
	@Test
	void decline_leavesNoFollow_tellsRequesterNothing_andAllowsANewRequest() throws Exception {
		follow(carol, "alice001").andExpect(status().isNoContent());
		long firstId = pendingRequestId(carol, "alice001");

		// step: alice declines
		mvc.perform(put(API + "/follow-requests/decline/" + firstId).header(HttpHeaders.AUTHORIZATION, bearer(alice)))
		   .andExpect(status().isNoContent());

		assertThat(count("SELECT count(*) FROM follows")).isZero();
		assertThat(jdbc.queryForObject("SELECT status FROM follow_requests WHERE id = ?", String.class, firstId))
		                                                                                                         .isEqualTo(
		                                                                                                               "DECLINED");
		assertThat(notifications(alice, carol, "FOLLOW_REQUEST_SENT")).isZero();
		assertThat(count("SELECT count(*) FROM notification WHERE recipient_id = ?", carol.getId())).isZero();

		// step: carol asks again
		follow(carol, "alice001").andExpect(status().isNoContent());
		assertThat(pendingRequestId(carol, "alice001")).isNotEqualTo(firstId);
		mvc.perform(getAs(alice, API + "/follow-requests/incoming/count")).andExpect(content().string("1"));
	}

	/**
	 * carol cancels her pending request: the row is gone and so is alice's "request sent"
	 * notification, so alice is not left with a request she can't act on. Catches a cancel that
	 * deletes the request but not the notification, which the response (204) can't show.
	 */
	@Test
	void cancel_removesTheRequestAndItsNotification() throws Exception {
		follow(carol, "alice001").andExpect(status().isNoContent());
		long requestId = pendingRequestId(carol, "alice001");

		mvc.perform(delete(API + "/follow-requests/cancel/" + requestId).header(HttpHeaders.AUTHORIZATION, bearer(carol)))
		   .andExpect(status().isNoContent());

		mvc.perform(getAs(alice, API + "/follow-requests/incoming/count")).andExpect(content().string("0"));
		assertThat(count("SELECT count(*) FROM follow_requests")).isZero();
		assertThat(notifications(alice, carol, "FOLLOW_REQUEST_SENT")).isZero();
	}

	/**
	 * Only the target may accept or decline, and only the requester may cancel. dave (a third
	 * party), carol answering her own request, and alice cancelling carol's all get 403, and
	 * afterwards the request is still PENDING with its notification and no follow. Catches a
	 * check against the wrong side of the request (requester vs target), which would let carol
	 * accept herself into a private account.
	 *
	 * <p>
	 * Designed status 403: {@code respondToFollowRequest} throws "You cannot respond to this follow
	 * request." and {@code cancelFollowRequest} "You cannot cancel this follow request.", both
	 * {@code ForbiddenException}, before anything is written. The DB checks follow because a 403
	 * alone can't show that nothing was written before the check ran.
	 */
	@Test
	void onlyTargetResponds_andOnlyRequesterCancels_othersGet403AndNothingChanges() throws Exception {
		follow(carol, "alice001").andExpect(status().isNoContent());
		long requestId = pendingRequestId(carol, "alice001");

		for (AppUser intruder : new AppUser[]{dave, carol}) {
			for (String action : new String[]{"accept", "decline"}) {
				mvc.perform(put(API + "/follow-requests/" + action + "/" + requestId).header(HttpHeaders.AUTHORIZATION,
				      bearer(intruder)))
				   .andExpect(status().isForbidden())
				   .andExpect(jsonPath("$.message").value("You cannot respond to this follow request."));
			}
		}
		for (AppUser intruder : new AppUser[]{dave, alice}) {
			mvc.perform(delete(API + "/follow-requests/cancel/" + requestId).header(HttpHeaders.AUTHORIZATION,
			      bearer(intruder)))
			   .andExpect(status().isForbidden())
			   .andExpect(jsonPath("$.message").value("You cannot cancel this follow request."));
		}

		assertThat(jdbc.queryForObject("SELECT status FROM follow_requests WHERE id = ?", String.class, requestId))
		                                                                                                           .isEqualTo(
		                                                                                                                 "PENDING");
		assertThat(count("SELECT count(*) FROM follows")).isZero();
		assertThat(notifications(alice, carol, "FOLLOW_REQUEST_SENT")).isEqualTo(1);
	}

	/**
	 * alice has two pending requests (carol, dave) and switches to public: the response says
	 * PUBLIC, both now follow her and see her post, both requests are ACCEPTED, each requester has a
	 * {@code FOLLOW_REQUEST_ACCEPTED}, and alice's two "requested to follow you" notifications are
	 * gone. Catches an auto-accept that stops after the first request, that flips the status
	 * without inserting the follows, or that leaves stale request notifications in alice's bell.
	 *
	 * <p>
	 * <b>Why the whole stack.</b> {@code FollowServiceTest} checks the loop against mocks.
	 * Here one {@code toggleAccountStatus} transaction loads the pending list, then for each request
	 * runs a native {@code insertIfAbsent}, saves the request and swaps notifications, all without
	 * {@code clearAutomatically}. The stale-context audit found no read after those writes in the
	 * method (the returned status is the in-memory one it just set); this test pins that every write
	 * in the loop really commits, read fresh by the following requests.
	 */
	@Test
	void goingPublic_acceptsEveryPendingRequest_inOneTransaction() throws Exception {
		Post post = givenPost(alice, "followers only");
		follow(carol, "alice001").andExpect(status().isNoContent());
		follow(dave, "alice001").andExpect(status().isNoContent());

		// step: alice goes public
		mvc.perform(patch(API + "/users/toggle-account-status").header(HttpHeaders.AUTHORIZATION, bearer(alice)))
		   .andExpect(status().isOk())
		   .andExpect(content().string("\"PUBLIC\""));

		// step: both requesters follow and see the post
		for (AppUser requester : new AppUser[]{carol, dave}) {
			mvc.perform(getAs(requester, API + "/follows/already-follows/alice001")).andExpect(content().string("true"));
			mvc.perform(getAs(requester, API + "/posts/get-by-id/" + post.getId())).andExpect(status().isOk());
			assertThat(notifications(requester, alice, "FOLLOW_REQUEST_ACCEPTED")).isEqualTo(1);
		}
		mvc.perform(getAs(alice, API + "/follows/user/alice001/follower-count")).andExpect(content().string("2"));
		mvc.perform(getAs(alice, API + "/follow-requests/incoming/count")).andExpect(content().string("0"));

		assertThat(count("SELECT count(*) FROM follow_requests WHERE status = 'ACCEPTED'")).isEqualTo(2);
		assertThat(count("SELECT count(*) FROM notification WHERE notification_type = 'FOLLOW_REQUEST_SENT'")).isZero();
	}

	private ResultActions follow(AppUser follower, String target) throws Exception {
		return mvc.perform(
		      post(API + "/follows/following/" + target).header(HttpHeaders.AUTHORIZATION, bearer(follower)));
	}

	/** The id of {@code requester}'s PENDING request to {@code target}, 0 if there is none. */
	private long pendingRequestId(AppUser requester, String target) throws Exception {
		return Long.parseLong(mvc.perform(getAs(requester, API + "/follows/pending-request/" + target))
		                         .andExpect(status().isOk())
		                         .andReturn()
		                         .getResponse()
		                         .getContentAsString());
	}
}
