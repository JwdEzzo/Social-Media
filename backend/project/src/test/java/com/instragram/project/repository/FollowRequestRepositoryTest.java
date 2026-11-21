package com.instragram.project.repository;

import static com.instragram.project.enums.FollowRequestStatus.ACCEPTED;
import static com.instragram.project.enums.FollowRequestStatus.DECLINED;
import static com.instragram.project.enums.FollowRequestStatus.PENDING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.enums.FollowRequestStatus;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.FollowRequest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * Not tested:
 * <ul>
 * <li>{@code existsByRequesterIdAndTargetIdAndStatus} and {@code findByRequesterIdAndTargetId}: no
 * callers. (The second would also throw once a pair has history, since the partial index allows
 * several rows per pair.)</li>
 * <li>The unpaged {@code findAllByTargetIdAndStatus}: the same derived filter as the paged one
 * tested below.</li>
 * </ul>
 */
class FollowRequestRepositoryTest extends RepositoryTestBase {

	@Autowired
	private FollowRequestRepository repository;

	private long requestCount(AppUser requester, AppUser target) {
		return jdbc.queryForObject(
		      "SELECT COUNT(*) FROM follow_requests WHERE requester_user_id = ? AND receiver_user_id = ?", Long.class,
		      requester.getId(), target.getId());
	}

	private static List<Long> ids(Page<FollowRequest> page) {
		return page.map(FollowRequest::getId)
		           .getContent();
	}

	// ---- insertPendingIfAbsent ----

	/*
	 * Native SQL skips FollowRequest's @PrePersist, which is what normally sets status and
	 * createdAt, so the INSERT sets both. A null status would match none of the status-filtered
	 * queries (the request would vanish from the target's inbox), and the requests page sorts on
	 * created_at.
	 */
	@Test
	void insertPendingIfAbsent_insertsPendingRowWithCreatedAt_whenNoRequestYet() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		flushAndClear();

		// Act
		int inserted = repository.insertPendingIfAbsent(alice.getId(), bob.getId());

		// Assert
		assertEquals(1, inserted);
		Map<String, Object> row = jdbc.queryForMap(
		      "SELECT status, created_at FROM follow_requests WHERE requester_user_id = ? AND receiver_user_id = ?",
		      alice.getId(), bob.getId());
		assertEquals("PENDING", row.get("status"));
		assertNotNull(row.get("created_at"));
	}

	/*
	 * Two clicks on "Follow" for a private account: the second request is skipped (0), not an
	 * error. The count afterwards checks the transaction is still usable: had the insert hit the
	 * partial index without ON CONFLICT, Postgres would have aborted the transaction and this
	 * query would fail.
	 */
	@Test
	void insertPendingIfAbsent_returnsZeroAndKeepsTransactionUsable_whenAlreadyPending() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		pendingRequest(alice, bob);
		flushAndClear();

		// Act
		int inserted = repository.insertPendingIfAbsent(alice.getId(), bob.getId());

		// Assert
		assertEquals(0, inserted);
		assertEquals(1, repository.countByTargetIdAndStatus(bob.getId(), PENDING));
	}

	/*
	 * The index is partial on purpose: an accepted request (then an unfollow) or a declined one
	 * stays as history, and the user can request again. Catches the index or the ON CONFLICT
	 * losing its WHERE, which would turn this into a permanent block after one decline.
	 */
	@ParameterizedTest(name = "after {0}")
	@EnumSource(value = FollowRequestStatus.class, names = {"ACCEPTED", "DECLINED"})
	void insertPendingIfAbsent_insertsNewRequest_whenEarlierOneWasAnswered(FollowRequestStatus earlier) {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		request(alice, bob, earlier);
		flushAndClear();

		// Act
		int inserted = repository.insertPendingIfAbsent(alice.getId(), bob.getId());

		// Assert
		assertEquals(1, inserted);
		assertEquals(2, requestCount(alice, bob));
	}

	// ---- deleteByIdAndStatus (cancel a request) ----

	// Cancelling a still-pending request deletes it and reports 1.
	@Test
	void deleteByIdAndStatus_deletesAndReturnsOne_whenStillPending() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		FollowRequest req = pendingRequest(alice, bob);
		flushAndClear();

		// Act
		int deleted = repository.deleteByIdAndStatus(req.getId(), PENDING);

		// Assert
		assertEquals(1, deleted);
		assertEquals(0, requestCount(alice, bob));
	}

	/*
	 * The race this query exists for: the target accepts while the requester cancels. The cancel
	 * arrives second and must not delete the now-ACCEPTED row (that would erase the history the
	 * follow was created from). Catches the status condition being dropped from the WHERE.
	 */
	@Test
	void deleteByIdAndStatus_returnsZeroAndKeepsRow_whenAlreadyAccepted() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		FollowRequest req = request(alice, bob, ACCEPTED);
		flushAndClear();

		// Act
		int deleted = repository.deleteByIdAndStatus(req.getId(), PENDING);

		// Assert
		assertEquals(0, deleted);
		assertEquals(1, requestCount(alice, bob));
	}

	// ---- status-filtered finders and counts ----

	/*
	 * After decline-then-request-again there are two rows for the pair. Responding must pick the
	 * PENDING one, not the old DECLINED one.
	 */
	@Test
	void findByRequesterIdAndTargetIdAndStatus_returnsPendingOne_whenPairHasHistory() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		request(alice, bob, DECLINED);
		FollowRequest current = pendingRequest(alice, bob);
		flushAndClear();

		// Act
		Optional<FollowRequest> found = repository.findByRequesterIdAndTargetIdAndStatus(alice.getId(),
		      bob.getId(), PENDING);

		// Assert
		assertEquals(current.getId(), found.orElseThrow()
		                                   .getId());
	}

	// The target's inbox: only PENDING requests addressed to them. Catches a missing status
	// filter (answered requests reappear) or the requester/target columns being swapped.
	@Test
	void findAllByTargetIdAndStatus_returnsOnlyPendingIncoming() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		AppUser dave = user("dave0001");
		FollowRequest fromAlice = pendingRequest(alice, bob);
		FollowRequest fromCarol = pendingRequest(carol, bob);
		request(dave, bob, DECLINED); // answered: not in the inbox
		pendingRequest(bob, alice); // outgoing from bob: not in his inbox
		flushAndClear();

		// Act
		Page<FollowRequest> result = repository.findAllByTargetIdAndStatus(bob.getId(), PENDING,
		      PageRequest.of(0, 20, Sort.by("id")));

		// Assert
		assertEquals(List.of(fromAlice.getId(), fromCarol.getId()), ids(result));
		assertEquals(2, result.getTotalElements());
	}

	// The requester's "sent" list: mirror of the inbox test.
	@Test
	void findAllByRequesterIdAndStatus_returnsOnlyPendingOutgoing() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		AppUser dave = user("dave0001");
		FollowRequest toBob = pendingRequest(alice, bob);
		FollowRequest toCarol = pendingRequest(alice, carol);
		request(alice, dave, ACCEPTED); // answered: not "sent" any more
		pendingRequest(bob, alice); // incoming to alice: not in her sent list
		flushAndClear();

		// Act
		Page<FollowRequest> result = repository.findAllByRequesterIdAndStatus(alice.getId(), PENDING,
		      PageRequest.of(0, 20, Sort.by("id")));

		// Assert
		assertEquals(List.of(toBob.getId(), toCarol.getId()), ids(result));
	}

	// The badge counts on both sides count only PENDING rows in their own direction.
	@Test
	void countByTargetAndByRequester_countOnlyPendingInTheirDirection() {
		// Arrange: bob has 2 pending incoming, 1 declined incoming and 1 pending outgoing
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		AppUser dave = user("dave0001");
		pendingRequest(alice, bob);
		pendingRequest(carol, bob);
		request(dave, bob, DECLINED);
		pendingRequest(bob, dave);
		flushAndClear();

		// Act
		long incoming = repository.countByTargetIdAndStatus(bob.getId(), PENDING);
		long outgoing = repository.countByRequesterIdAndStatus(bob.getId(), PENDING);

		// Assert
		assertEquals(2, incoming);
		assertEquals(1, outgoing);
	}

	// An account with no requests gets an empty inbox and a zero count, not an error.
	@Test
	void findAllByTargetIdAndStatus_returnsEmpty_whenNoRequests() {
		// Arrange
		AppUser bob = user("bob00001");
		flushAndClear();

		// Act
		Page<FollowRequest> result = repository.findAllByTargetIdAndStatus(bob.getId(), PENDING,
		      PageRequest.of(0, 20));

		// Assert
		assertTrue(result.isEmpty());
		assertEquals(0, repository.countByTargetIdAndStatus(bob.getId(), PENDING));
	}
}
