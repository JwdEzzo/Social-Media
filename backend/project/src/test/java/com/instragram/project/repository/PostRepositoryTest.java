package com.instragram.project.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.PostLike;
import com.instragram.project.model.PostSave;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * The privacy matrix. Every query that takes {@code :viewer} is run once per kind of viewer
 * against the same cast, and each row lists by hand which posts that viewer must get back.
 *
 * <p>
 * <b>The cast</b> (built in {@link #buildCast()}):
 * <ul>
 * <li>{@code pubowner1}, PUBLIC, posts {@code pub} ("Sunset at the beach") and {@code other}
 * ("Lunch").</li>
 * <li>{@code privowner}, PRIVATE, posts {@code priv} ("SUNSET in the hills").</li>
 * <li>{@code follower1} follows both owners.</li>
 * <li>{@code stranger1} has no relation to anyone.</li>
 * <li>{@code pending01} has only a PENDING request to {@code privowner}. A pending request is not
 * a follow, so this viewer must be treated exactly like the stranger.</li>
 * <li>Every viewer except the anonymous one likes and saves {@code pub} and {@code priv} (never
 * {@code other}), as if they did it back when they could see both.</li>
 * </ul>
 *
 * <p>
 * The rule under test (VISIBLE_TO_VIEWER, mirroring FollowService.canView): a post is visible
 * when its owner is PUBLIC, or is the viewer, or is followed by the viewer. So {@code pub} and
 * {@code other} are visible to everyone; {@code priv} only to {@code privowner} and
 * {@code follower1}.
 *
 * <p>
 * Every matrix check runs the query twice: page size 20 for the content, and page size 1 for
 * the total. Spring Data skips the countQuery when the first page is not full, so only the second
 * call proves the separately written countQuery applies the same filter.
 *
 * <p>
 * Not tested: {@code countByAppUserUsername} (plain derived count).
 */
class PostRepositoryTest extends RepositoryTestBase {

	@Autowired
	private PostRepository repository;

	/** The query under test, called with a viewer and a page request. */
	@FunctionalInterface
	private interface PostQuery {
		Page<Post> run(String viewer, Pageable pageable);
	}

	private AppUser pubOwner;
	private AppUser privOwner;
	private AppUser follower;
	private AppUser stranger;
	private AppUser pending;
	private Map<String, Long> postIds;

	@BeforeEach
	void buildCast() {
		pubOwner = user("pubowner1");
		privOwner = makePrivate(user("privowner"));
		follower = user("follower1");
		stranger = user("stranger1");
		pending = user("pending01");

		Post pub = post(pubOwner, "Sunset at the beach");
		Post other = post(pubOwner, "Lunch");
		Post priv = post(privOwner, "SUNSET in the hills");
		postIds = Map.of("pub", pub.getId(), "other", other.getId(), "priv", priv.getId());

		follow(follower, pubOwner);
		follow(follower, privOwner);
		pendingRequest(pending, privOwner);

		for (AppUser viewer : List.of(privOwner, follower, stranger, pending)) {
			like(viewer, pub);
			like(viewer, priv);
			save(viewer, pub);
			save(viewer, priv);
		}
		// Every query must hit SQL, not the persistence context (see RepositoryTestBase).
		flushAndClear();
	}

	/** Maps the CSV viewer column to a username; "anonymous" is a logged-out request. */
	private static String viewer(String name) {
		return name.equals("anonymous") ? null : name;
	}

	/** Runs {@code query} for {@code viewerName} and checks both content and countQuery total. */
	private void assertVisible(PostQuery query, String viewerName, String expectedKeys) {
		Set<Long> expected = expectedKeys == null
		      ? Set.of()
		      : Arrays.stream(expectedKeys.split(" "))
		              .map(postIds::get)
		              .collect(Collectors.toSet());
		String viewer = viewer(viewerName);

		Set<Long> content = query.run(viewer, PageRequest.of(0, 20))
		                         .map(Post::getId)
		                         .toSet();
		long total = query.run(viewer, PageRequest.of(0, 1))
		                  .getTotalElements();

		assertEquals(expected, content, "content");
		assertEquals(expected.size(), total, "countQuery total");
	}

	// ---- findVisibleByOwnerUsername (a profile's grid) ----

	/*
	 * One row per viewer, both columns of the matrix in each row: the public profile always shows
	 * its two posts; the private one shows "priv" only to its owner and its follower. The pending
	 * row is the one most likely to regress: treating a request as a follow would leak private
	 * posts before the owner accepts.
	 */
	@ParameterizedTest(name = "viewer={0}: public profile [{1}], private profile [{2}]")
	@CsvSource({ //
	      "anonymous, pub other, ", //
	      "privowner, pub other, priv", //
	      "follower1, pub other, priv", //
	      "stranger1, pub other, ", //
	      "pending01, pub other, " //
	})
	void findVisibleByOwnerUsername_followsPrivacyMatrix(String viewer, String publicProfile,
	      String privateProfile) {
		assertVisible((v, p) -> repository.findVisibleByOwnerUsername("pubowner1", v, p), viewer, publicProfile);
		assertVisible((v, p) -> repository.findVisibleByOwnerUsername("privowner", v, p), viewer, privateProfile);
	}

	// ---- findAllVisibleTo (GET /posts) ----

	// The explore feed across all owners. Catches any clause of VISIBLE_TO_VIEWER being dropped
	// from this query's main or count part.
	@ParameterizedTest(name = "viewer={0} sees [{1}]")
	@CsvSource({ //
	      "anonymous, pub other", //
	      "privowner, pub other priv", //
	      "follower1, pub other priv", //
	      "stranger1, pub other", //
	      "pending01, pub other" //
	})
	void findAllVisibleTo_followsPrivacyMatrix(String viewer, String expected) {
		assertVisible(repository::findAllVisibleTo, viewer, expected);
	}

	// ---- findAllPostsExceptByCurrentUser (GET /posts/excluded) ----

	/*
	 * Same matrix minus the viewer's own posts: privowner no longer gets "priv" back, even though
	 * it is visible to them. No anonymous row: the endpoint requires authentication, and with a
	 * null viewer "username != NULL" would match nothing anyway.
	 */
	@ParameterizedTest(name = "viewer={0} sees [{1}]")
	@CsvSource({ //
	      "privowner, pub other", //
	      "follower1, pub other priv", //
	      "stranger1, pub other", //
	      "pending01, pub other" //
	})
	void findAllPostsExceptByCurrentUser_followsPrivacyMatrixMinusOwnPosts(String viewer, String expected) {
		assertVisible(repository::findAllPostsExceptByCurrentUser, viewer, expected);
	}

	// ---- findPostsLikedByUser / findPostsSavedByUser ----

	/*
	 * Every viewer here liked both "pub" and "priv". stranger1 and pending01 must still lose "priv":
	 * a like made while following (or a leaked id) is not permission to see the post now. "other"
	 * was never liked, so it must not appear for anyone (the like filter itself).
	 */
	@ParameterizedTest(name = "viewer={0} sees [{1}]")
	@CsvSource({ //
	      "privowner, pub priv", //
	      "follower1, pub priv", //
	      "stranger1, pub", //
	      "pending01, pub" //
	})
	void findPostsLikedByUser_hidesLikedPostsTheViewerCannotSee(String viewer, String expected) {
		assertVisible(repository::findPostsLikedByUser, viewer, expected);
	}

	// Same cast and reasoning as the liked list, through the saves table.
	@ParameterizedTest(name = "viewer={0} sees [{1}]")
	@CsvSource({ //
	      "privowner, pub priv", //
	      "follower1, pub priv", //
	      "stranger1, pub", //
	      "pending01, pub" //
	})
	void findPostsSavedByUser_hidesSavedPostsTheViewerCannotSee(String viewer, String expected) {
		assertVisible(repository::findPostsSavedByUser, viewer, expected);
	}

	/*
	 * The Javadoc's claim: PostLike stays the first alias, so ?sort=createdAt orders by when the
	 * post was LIKED, not when it was posted. The timestamps are set so the two orders disagree:
	 * the older post was liked more recently. Catches a refactor that makes Post the main alias
	 * (the liked tab would then sort by post date).
	 *
	 * createdAt is set after persist because @PrePersist overwrites it; the flush writes it.
	 */
	@Test
	void findPostsLikedByUser_sortsByLikeTime_notPostTime() {
		// Arrange
		AppUser liker = user("liker001");
		Post olderPost = post(pubOwner, "older");
		Post newerPost = post(pubOwner, "newer");
		olderPost.setCreatedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
		newerPost.setCreatedAt(LocalDateTime.of(2026, 6, 1, 0, 0));
		PostLike likeOfNewer = like(liker, newerPost);
		PostLike likeOfOlder = like(liker, olderPost);
		likeOfNewer.setCreatedAt(LocalDateTime.of(2026, 7, 1, 0, 0));
		likeOfOlder.setCreatedAt(LocalDateTime.of(2026, 8, 1, 0, 0)); // liked last
		flushAndClear();

		// Act
		Page<Post> result = repository.findPostsLikedByUser("liker001",
		      PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt")));

		// Assert
		assertEquals(List.of(olderPost.getId(), newerPost.getId()), result.map(Post::getId)
		                                                                  .getContent());
	}

	// Same alias rule for saves: ?sort=createdAt orders by when the post was saved.
	@Test
	void findPostsSavedByUser_sortsBySaveTime_notPostTime() {
		// Arrange
		AppUser saver = user("saver001");
		Post olderPost = post(pubOwner, "older");
		Post newerPost = post(pubOwner, "newer");
		olderPost.setCreatedAt(LocalDateTime.of(2026, 1, 1, 0, 0));
		newerPost.setCreatedAt(LocalDateTime.of(2026, 6, 1, 0, 0));
		PostSave saveOfNewer = save(saver, newerPost);
		PostSave saveOfOlder = save(saver, olderPost);
		saveOfNewer.setCreatedAt(LocalDateTime.of(2026, 7, 1, 0, 0));
		saveOfOlder.setCreatedAt(LocalDateTime.of(2026, 8, 1, 0, 0)); // saved last
		flushAndClear();

		// Act
		Page<Post> result = repository.findPostsSavedByUser("saver001",
		      PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt")));

		// Assert
		assertEquals(List.of(olderPost.getId(), newerPost.getId()), result.map(Post::getId)
		                                                                  .getContent());
	}

	// ---- findByDescriptionContaining (post search) ----

	/*
	 * The term "sunset" in lower case matches "Sunset ..." and "SUNSET ..." (case-insensitive on
	 * both sides) and never "Lunch". On top of that, the matrix: "priv" only for its owner and
	 * follower. Catches search being a way around privacy.
	 */
	@ParameterizedTest(name = "viewer={0} finds [{1}]")
	@CsvSource({ //
	      "anonymous, pub", //
	      "privowner, pub priv", //
	      "follower1, pub priv", //
	      "stranger1, pub", //
	      "pending01, pub" //
	})
	void findByDescriptionContaining_matchesIgnoringCase_withinPrivacyMatrix(String viewer, String expected) {
		assertVisible((v, p) -> repository.findByDescriptionContaining("sunset", v, p), viewer, expected);
	}

	// Catches a lost escape(): "%" would become LIKE '%%%' and return every visible post.
	@Test
	void findByDescriptionContaining_returnsEmpty_whenTermIsPercent() {
		// Act
		Page<Post> result = repository.findByDescriptionContaining("%", "follower1", PageRequest.of(0, 20));

		// Assert
		assertEquals(0, result.getTotalElements());
	}

	// ---- findPostsByFollowing (home feed) ----

	/*
	 * No VISIBLE_TO_VIEWER here: following someone is itself what makes their posts visible. So
	 * the row that matters is pending01: a pending request must not put privowner's post in the
	 * feed. privowner follows nobody, so their own post is not in their feed either.
	 */
	@ParameterizedTest(name = "viewer={0} gets [{1}]")
	@CsvSource({ //
	      "privowner, ", //
	      "follower1, pub other priv", //
	      "stranger1, ", //
	      "pending01, " //
	})
	void findPostsByFollowing_returnsOnlyFollowedOwnersPosts(String viewer, String expected) {
		Long viewerId = Map.of("privowner", privOwner, "follower1", follower, "stranger1", stranger, "pending01",
		      pending)
		                   .get(viewer)
		                   .getId();
		assertVisible((v, p) -> repository.findPostsByFollowing(viewerId, p), viewer, expected);
	}

	// ---- findPrivateAccountPostsIfFollowing ----

	// Only a real follow unlocks the private account's posts; a pending request or nothing
	// gives an empty page.
	@ParameterizedTest(name = "viewer={0} gets [{1}]")
	@CsvSource({ //
	      "follower1, priv", //
	      "stranger1, ", //
	      "pending01, " //
	})
	void findPrivateAccountPostsIfFollowing_requiresAFollow(String viewer, String expected) {
		assertVisible((v, p) -> repository.findPrivateAccountPostsIfFollowing(v, "privowner", p), viewer, expected);
	}
}
