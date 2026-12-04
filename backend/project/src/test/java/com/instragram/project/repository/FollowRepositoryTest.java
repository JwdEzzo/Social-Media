package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.model.AppUser;
import java.sql.Timestamp;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/**
 * Not tested (plain derived): {@code findByFollowerAndFollowing},
 * {@code existsByFollowerAndFollowing}, {@code findByFollower}. Usernames are lowercase so sorting
 * ignores the DB collation.
 */
class FollowRepositoryTest extends RepositoryTestBase {

	@Autowired
	private FollowRepository repository;

	private static List<String> usernames(Page<AppUser> page) {
		return page.map(AppUser::getUsername)
		      .getContent();
	}

	private boolean followExists(AppUser follower, AppUser following) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM follows WHERE follower_id = ? AND following_id = ?",
		      Long.class, follower.getId(), following.getId()) == 1;
	}

	// ---- insertIfAbsent ----

	// FollowService treats 1 as "followed now" and 0 as "already following". Catches the
	// insert silently doing nothing (0 on the first call) for a new pair.
	@Test
	void insertIfAbsent_returnsOne_whenPairIsNew() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		flushAndClear();

		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), bob.getId());

		// Assert
		assertEquals(1, inserted);
		assertTrue(followExists(alice, bob));
	}

	/*
	 * A double-click sends two follows; the second must return 0, not throw. The count afterwards
	 * is the real check: a plain INSERT hitting the constraint aborts the Postgres transaction,
	 * failing every later statement in the service method.
	 */
	@Test
	void insertIfAbsent_returnsZeroAndKeepsTransactionUsable_whenPairExists() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		follow(alice, bob);
		flushAndClear();

		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), bob.getId());

		// Assert
		assertEquals(0, inserted);
		assertEquals(1, repository.countByFollowing(em.find(AppUser.class, bob.getId())));
	}

	// Native SQL skips Follow's @PrePersist, so the query sets followed_at itself. Catches that
	// column being dropped from the INSERT, which would leave a null timestamp on new follows.
	@Test
	void insertIfAbsent_setsFollowedAt() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		flushAndClear();

		// Act
		repository.insertIfAbsent(alice.getId(), bob.getId());

		// Assert
		Timestamp followedAt = jdbc.queryForObject(
		      "SELECT followed_at FROM follows WHERE follower_id = ? AND following_id = ?", Timestamp.class,
		      alice.getId(), bob.getId());
		assertNotNull(followedAt);
	}

	// A follow is directional: bob following alice is a different row. Catches ON CONFLICT
	// treating the reverse pair as a duplicate (e.g. a constraint on the wrong columns).
	@Test
	void insertIfAbsent_returnsOne_whenOnlyReversePairExists() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		follow(bob, alice);
		flushAndClear();

		// Act
		int inserted = repository.insertIfAbsent(alice.getId(), bob.getId());

		// Assert
		assertEquals(1, inserted);
	}

	// ---- deleteByFollowerAndFollowing ----

	// Unfollow removes exactly that row and reports 1. Catches a WHERE that is too wide: the
	// reverse follow (bob -> alice) and alice's other follow must survive.
	@Test
	void deleteByFollowerAndFollowing_deletesOnlyThatPair() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		follow(alice, bob);
		follow(bob, alice);
		follow(alice, carol);
		flushAndClear();

		// Act
		int deleted = repository.deleteByFollowerAndFollowing(alice, bob);

		// Assert
		assertEquals(1, deleted);
		assertFalse(followExists(alice, bob));
		assertTrue(followExists(bob, alice));
		assertTrue(followExists(alice, carol));
	}

	// The concurrent-unfollow case: the row is already gone, the service sees 0 and stops
	// instead of decrementing anything or throwing.
	@Test
	void deleteByFollowerAndFollowing_returnsZero_whenNotFollowing() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		flushAndClear();

		// Act
		int deleted = repository.deleteByFollowerAndFollowing(alice, bob);

		// Assert
		assertEquals(0, deleted);
	}

	// ---- countByFollower / countByFollowing ----

	// The names read backwards at a glance ("count by follower" = how many this user follows).
	// Pins the direction so a swap in the profile counts shows up here.
	@Test
	void countByFollowerAndFollowing_countTheRightDirection() {
		// Arrange: alice follows bob and carol; only carol follows alice
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		follow(alice, bob);
		follow(alice, carol);
		follow(carol, alice);
		flushAndClear();
		AppUser aliceRead = em.find(AppUser.class, alice.getId());

		// Act
		long following = repository.countByFollower(aliceRead);
		long followers = repository.countByFollowing(aliceRead);

		// Assert
		assertEquals(2, following);
		assertEquals(1, followers);
	}

	// ---- findFollowersByUserId / findFollowingsByUserId ----

	/*
	 * Followers of alice are users whose follow row points AT her; bob (followed by her) and dave
	 * must not appear. Sorted by username because AppUser must stay the main alias for
	 * ?sort=username.
	 */
	@Test
	void findFollowersByUserId_returnsOnlyFollowers_sortedByUsername() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		AppUser erin = user("erin0001");
		user("dave0001");
		follow(erin, alice);
		follow(carol, alice);
		follow(alice, bob);
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findFollowersByUserId(alice.getId(),
		      PageRequest.of(0, 20, Sort.by("username")));

		// Assert
		assertEquals(List.of("carol001", "erin0001"), usernames(result));
	}

	// Mirror of the above. Catches the two queries' subqueries being swapped (a copy-paste
	// slip would show followers on the "following" tab).
	@Test
	void findFollowingsByUserId_returnsOnlyFollowedUsers_sortedByUsername() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		AppUser erin = user("erin0001");
		follow(alice, erin);
		follow(alice, bob);
		follow(carol, alice);
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findFollowingsByUserId(alice.getId(),
		      PageRequest.of(0, 20, Sort.by("username")));

		// Assert
		assertEquals(List.of("bob00001", "erin0001"), usernames(result));
	}

	// The countQuery is written separately from the main query (on Follow, not AppUser). Catches
	// it counting the wrong direction or every follow, which shows as wrong page totals.
	@Test
	void findFollowersByUserId_countsOnlyFollowers_whenResultSpansPages() {
		// Arrange: three followers of alice, plus two follows that must not be counted
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		AppUser dave = user("dave0001");
		follow(bob, alice);
		follow(carol, alice);
		follow(dave, alice);
		follow(alice, bob);
		follow(bob, carol);
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findFollowersByUserId(alice.getId(),
		      PageRequest.of(0, 2, Sort.by("username")));

		// Assert
		assertEquals(List.of("bob00001", "carol001"), usernames(result));
		assertEquals(3, result.getTotalElements());
	}

	// Same check for the following list's separate countQuery.
	@Test
	void findFollowingsByUserId_countsOnlyFollowings_whenResultSpansPages() {
		// Arrange: alice follows three users; two other follows must not be counted
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		AppUser carol = user("carol001");
		AppUser dave = user("dave0001");
		follow(alice, bob);
		follow(alice, carol);
		follow(alice, dave);
		follow(bob, alice);
		follow(bob, carol);
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findFollowingsByUserId(alice.getId(),
		      PageRequest.of(0, 2, Sort.by("username")));

		// Assert
		assertEquals(List.of("bob00001", "carol001"), usernames(result));
		assertEquals(3, result.getTotalElements());
	}

	// A user nobody follows gets an empty page with a zero total, not an error.
	@Test
	void findFollowersByUserId_returnsEmpty_whenNoFollowers() {
		// Arrange
		AppUser alice = user("alice001");
		AppUser bob = user("bob00001");
		follow(alice, bob);
		flushAndClear();

		// Act
		Page<AppUser> result = repository.findFollowersByUserId(alice.getId(), PageRequest.of(0, 20));

		// Assert
		assertTrue(result.isEmpty());
		assertEquals(0, result.getTotalElements());
	}
}
