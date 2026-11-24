package com.instragram.project.integration;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.instragram.project.model.Comment;
import com.instragram.project.model.CommentReply;
import com.instragram.project.model.Post;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/**
 * A private account's content through every read endpoint, one row per kind of viewer.
 *
 * <p>
 * <b>Why the whole stack.</b> {@code PostRepositoryTest}'s privacy matrix proves the visibility
 * queries, and {@code FollowServiceTest} proves {@code canView}. Neither can show that an endpoint
 * actually goes through them: a controller or service that called a plain {@code findById} or
 * {@code findAll} would pass every lower-level test and still leak. These tests ask the endpoints.
 *
 * <p>
 * <b>Cast.</b> alice is PRIVATE and owns the post, its comment and the reply. bob follows her.
 * carol doesn't follow her. dave only has a PENDING request, which must count for nothing. And
 * the anonymous visitor (no token), which the public GETs in {@code SecurityConfig.PUBLIC_GETS}
 * let through to the service. carol also has a public post with "lake" in it, so a hidden result
 * is an empty-of-alice answer and not an empty table.
 *
 * <p>
 * <b>Designed statuses.</b> Lists (posts by user, the feeds, search) answer 200 and leave alice's
 * post out: the repository's {@code VISIBLE_TO_VIEWER} filters the rows. Single items and
 * everything hanging off a post (the post by id, comments, replies, likers, the post-level counts)
 * answer 403 "This account is private.", from {@code FollowService.requireCanView} or
 * {@code PostService.getPostById}. Endpoints marked {@code isAuthenticated()} answer an anonymous
 * caller 401 before any of that runs.
 */
class PrivacyFlowTest extends IntegrationTestBase {

	private static final String API = "/api/instagram";
	private static final String PRIVATE = "This account is private.";

	/** Who is asking, and whether the visibility rule lets them see alice's content. */
	enum Viewer {
		OWNER(true), FOLLOWER(true), STRANGER(false), PENDING(false), ANONYMOUS(false);

		final boolean seesAlice;

		Viewer(boolean seesAlice) {
			this.seesAlice = seesAlice;
		}
	}

	private AppUser alice;
	private AppUser bob;
	private AppUser carol;
	private AppUser dave;
	private Post post;
	private Post carolsPost;
	private Comment comment;
	private CommentReply reply;

	@BeforeEach
	void cast() {
		alice = givenPrivateUser("alice001");
		bob = givenUser("bob00001");
		carol = givenUser("carol001");
		dave = givenUser("dave0001");
		givenFollow(bob, alice);
		givenFollow(alice, bob);
		givenPendingRequest(dave, alice);

		post = givenPost(alice, "sunset at the lake");
		comment = givenComment(alice, post, "first");
		reply = givenReply(alice, comment, "second");
		givenPostLike(bob, post);
		givenPostSave(bob, post);
		givenCommentLike(bob, comment);
		givenReplyLike(bob, reply);
		carolsPost = givenPost(carol, "another lake");
	}

	private AppUser as(Viewer viewer) {
		return switch (viewer) {
			case OWNER -> alice;
			case FOLLOWER -> bob;
			case STRANGER -> carol;
			case PENDING -> dave;
			case ANONYMOUS -> null;
		};
	}

	/**
	 * The post lists: alice's profile grid, the post by id, the main feed and the description
	 * search. Owner and follower find the post, everyone else gets a 403 for the post by id and lists
	 * without it. Catches an endpoint that skips the viewer (passes null, or uses the unfiltered
	 * query), which every repository test would miss. carol's own post is in the feed and the search
	 * for every viewer, so "alice's post missing" never comes from an empty answer.
	 *
	 * <p>
	 * Which row and why: STRANGER and PENDING are both logged in and not following (a request is
	 * not a follow until accepted); ANONYMOUS reaches these public GETs with a null viewer, which
	 * {@code VISIBLE_TO_VIEWER} matches to public accounts only.
	 */
	@ParameterizedTest
	@EnumSource(Viewer.class)
	void postsOfPrivateAccount_reachOnlyOwnerAndFollower(Viewer viewer) throws Exception {
		AppUser user = as(viewer);
		int postId = post.getId().intValue();

		// step: alice's profile grid
		mvc.perform(getAs(user, API + "/posts/user/alice001"))
		      .andExpect(status().isOk())
		      .andExpect(jsonPath("$.content.length()").value(viewer.seesAlice ? 1 : 0));

		// step: the post by id
		ResultActions byId = mvc.perform(getAs(user, API + "/posts/get-by-id/" + postId));
		if (viewer.seesAlice) {
			byId.andExpect(status().isOk()).andExpect(jsonPath("$.username").value("alice001"));
		} else {
			byId.andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value(PRIVATE));
		}

		// step: the main feed and the search both still carry carol's public post
		for (String url : List.of(API + "/posts", API + "/searches/search-posts/containing?q=lake")) {
			mvc.perform(getAs(user, url))
			      .andExpect(status().isOk())
			      .andExpect(jsonPath("$.content[*].id").value(hasItem(carolsPost.getId().intValue())))
			      .andExpect(jsonPath("$.content[*].id").value(viewer.seesAlice ? hasItem(postId) : not(hasItem(postId))));
		}
	}

	/**
	 * The logged-in feeds: "everyone but me" ({@code /posts/excluded}), "people I follow"
	 * ({@code /posts/my-followers}) and the private-profile grid
	 * ({@code /posts/private-account/alice001}). Only bob gets alice's post; carol and dave get
	 * answers without it. Catches an "excluded" feed built on a query without the visibility clause,
	 * and a following feed or private grid that counts a PENDING request as a follow.
	 *
	 * <p>
	 * Not run for OWNER (alice's own posts are excluded from "everyone but me" by design, and she
	 * does not follow herself) or ANONYMOUS (all three are {@code isAuthenticated()}, so 401;
	 * {@code SecurityAccessTest} pins that).
	 */
	@ParameterizedTest
	@EnumSource(names = {"FOLLOWER", "STRANGER", "PENDING"})
	void loggedInFeeds_includePrivatePostOnlyForFollower(Viewer viewer) throws Exception {
		AppUser user = as(viewer);
		int postId = post.getId().intValue();

		for (String url : List.of(API + "/posts/excluded", API + "/posts/my-followers",
		      API + "/posts/private-account/alice001")) {
			mvc.perform(getAs(user, url))
			      .andExpect(status().isOk())
			      .andExpect(jsonPath("$.content[*].id").value(viewer.seesAlice ? hasItem(postId) : not(hasItem(postId))));
		}
	}

	/**
	 * The conversation under alice's post: the comment list and the reply list. Visible to owner
	 * and follower, 403 for everyone else, including the anonymous visitor (both are public GETs,
	 * so the 403 comes from {@code requireCanView} with a null viewer, not from security). Catches a
	 * comment or reply endpoint that loads by post or comment id without checking the post's owner,
	 * the leak B4 fixed.
	 */
	@ParameterizedTest
	@EnumSource(Viewer.class)
	void commentsAndReplies_reachOnlyOwnerAndFollower(Viewer viewer) throws Exception {
		AppUser user = as(viewer);

		ResultActions comments = mvc.perform(getAs(user, API + "/comments/post/" + post.getId()));
		ResultActions replies = mvc.perform(getAs(user, API + "/comment-replies/comment/" + comment.getId()));

		if (viewer.seesAlice) {
			comments.andExpect(status().isOk()).andExpect(jsonPath("$.content[0].content").value("first"));
			replies.andExpect(status().isOk()).andExpect(jsonPath("$.content[0].content").value("second"));
		} else {
			comments.andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value(PRIVATE));
			replies.andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value(PRIVATE));
		}
	}

	/**
	 * The six counts that hang off alice's post (likes, saves, comments, replies, comment likes,
	 * reply likes): each is 1 for owner and follower, and 403 for everyone else. Counts leak too:
	 * "this private post has 1 comment" tells a stranger the account is active and engaged with.
	 * The service intent is explicit: {@code requireCanView}'s Javadoc lists counts with the other
	 * reads. Catches a count endpoint that passes the viewer as null or skips the check, which the
	 * mocked service tests can't see from the controller's side.
	 */
	@ParameterizedTest
	@EnumSource(Viewer.class)
	void postLevelCounts_reachOnlyOwnerAndFollower(Viewer viewer) throws Exception {
		AppUser user = as(viewer);

		for (String url : List.of( //
		      API + "/post-likes/post/" + post.getId() + "/like-count", //
		      API + "/post-saves/post/" + post.getId() + "/save-count", //
		      API + "/comments/post/" + post.getId() + "/comment-count", //
		      API + "/comment-replies/comment/" + comment.getId() + "/reply-count", //
		      API + "/comment-likes/comment/" + comment.getId() + "/like-count", //
		      API + "/comment-reply-likes/comment-reply/" + reply.getId() + "/like-count")) {
			ResultActions count = mvc.perform(getAs(user, url));
			if (viewer.seesAlice) {
				count.andExpect(status().isOk()).andExpect(content().string("1"));
			} else {
				count.andExpect(status().isForbidden()).andExpect(jsonPath("$.message").value(PRIVATE));
			}
		}
	}

	/**
	 * Who liked alice's post, and who follows her or whom she follows: lists of people, which for a
	 * private account are as private as the posts. Owner and follower see bob; carol and dave get
	 * 403; anonymous gets 401 (all three are {@code isAuthenticated()}). Catches the B5 leak
	 * (follower lists of private accounts public) coming back, and a likers list that checks the
	 * liker instead of the post's owner.
	 */
	@ParameterizedTest
	@EnumSource(Viewer.class)
	void likersAndFollowLists_reachOnlyOwnerAndFollower(Viewer viewer) throws Exception {
		AppUser user = as(viewer);

		for (String url : List.of(API + "/users/liked-post/" + post.getId(),
		      API + "/users/followers/" + alice.getId(), API + "/users/followings/" + alice.getId())) {
			ResultActions people = mvc.perform(getAs(user, url));
			switch (viewer) {
				case OWNER, FOLLOWER -> people.andExpect(status().isOk())
				      .andExpect(jsonPath("$.content[*].username").value(hasItem("bob00001")));
				case STRANGER, PENDING -> people.andExpect(status().isForbidden())
				      .andExpect(jsonPath("$.message").value(PRIVATE));
				case ANONYMOUS -> people.andExpect(status().isUnauthorized());
			}
		}
	}

	/**
	 * The profile header counts (posts, followers, following) are public even for a private
	 * account: the stranger and the anonymous visitor read 1 / 1 / 1. That is the intended design,
	 * not a leak: they are in {@code PUBLIC_GETS} and the services take no viewer, so a private
	 * profile can still show its header, as on Instagram. Pinned so that closing them is a
	 * decision, not an accident.
	 */
	@Test
	void profileHeaderCounts_arePublic_evenForPrivateAccount() throws Exception {
		for (AppUser user : new AppUser[]{carol, null}) {
			mvc.perform(getAs(user, API + "/posts/user/alice001/count"))
			      .andExpect(status().isOk())
			      .andExpect(content().string("1"));
			mvc.perform(getAs(user, API + "/follows/user/alice001/follower-count"))
			      .andExpect(status().isOk())
			      .andExpect(content().string("1"));
			mvc.perform(getAs(user, API + "/follows/user/alice001/following-count"))
			      .andExpect(status().isOk())
			      .andExpect(content().string("1"));
		}
	}

	/**
	 * The story the matrix starts from: erin is public, carol (a stranger) and bob (a follower)
	 * both like and save her post, then erin switches to private over HTTP. From then on carol
	 * gets 403 for the post and it drops out of her liked and saved tabs, while bob's tabs keep
	 * it. Catches a toggle that doesn't commit, and liked/saved queries that join the like rows
	 * without the visibility clause (the rows still exist; only the filter hides them).
	 *
	 * <p>
	 * <b>Why the whole stack.</b> The repository test sets the status on an entity; here the
	 * status comes from {@code toggle-account-status} in its own transaction, and the next requests
	 * read it fresh. The like and save rows stay in the DB on purpose: if erin goes public again,
	 * carol's likes are back.
	 */
	@Test
	void goingPrivate_dropsPostFromStrangersLikedAndSavedTabs_butNotFromFollowers() throws Exception {
		AppUser erin = givenUser("erin0001");
		givenFollow(bob, erin);
		Post erinsPost = givenPost(erin, "public for now");
		int postId = erinsPost.getId().intValue();
		for (AppUser liker : List.of(carol, bob)) {
			givenPostLike(liker, erinsPost);
			givenPostSave(liker, erinsPost);
		}

		// step: while public, carol sees it in both tabs
		mvc.perform(getAs(carol, API + "/posts/liked-by-me"))
		      .andExpect(jsonPath("$.content[*].id").value(hasItem(postId)));
		mvc.perform(getAs(carol, API + "/posts/saved-by-me"))
		      .andExpect(jsonPath("$.content[*].id").value(hasItem(postId)));

		// step: erin goes private
		mvc.perform(patch(API + "/users/toggle-account-status").header(HttpHeaders.AUTHORIZATION, bearer(erin)))
		      .andExpect(status().isOk())
		      .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
		      .andExpect(content().string("\"PRIVATE\""));

		// step: carol loses it, bob keeps it
		mvc.perform(getAs(carol, API + "/posts/get-by-id/" + postId)).andExpect(status().isForbidden());
		mvc.perform(getAs(carol, API + "/posts/liked-by-me"))
		      .andExpect(status().isOk())
		      .andExpect(jsonPath("$.content[*].id").value(not(hasItem(postId))));
		mvc.perform(getAs(carol, API + "/posts/saved-by-me"))
		      .andExpect(status().isOk())
		      .andExpect(jsonPath("$.content[*].id").value(not(hasItem(postId))));
		mvc.perform(getAs(bob, API + "/posts/liked-by-me")).andExpect(jsonPath("$.content[*].id").value(hasItem(postId)));
		mvc.perform(getAs(bob, API + "/posts/saved-by-me")).andExpect(jsonPath("$.content[*].id").value(hasItem(postId)));
	}

	/**
	 * Known decision, not a bug: the post image and the profile picture of a private account are
	 * served to an anonymous visitor. {@code <img src>} sends no token, so these two routes are in
	 * {@code PUBLIC_GETS} on purpose (see its Javadoc and B46), and the services take no viewer.
	 * The ids are sequential, so the bytes are guessable; the posts, captions and comments around
	 * them stay closed. Pinned so that closing them is a deliberate change (it needs signed or
	 * cookie-authenticated image URLs on the frontend first).
	 */
	@Test
	void imagesOfPrivateAccount_areServedToAnonymous_byDesign() throws Exception {
		byte[] postBytes = {1, 2, 3, 4};
		byte[] avatarBytes = {5, 6, 7};
		givenPostImage(post, postBytes, "image/png");
		givenProfilePicture(alice, avatarBytes, "image/jpeg");

		mvc.perform(getAs(null, API + "/posts/image/" + post.getId()))
		      .andExpect(status().isOk())
		      .andExpect(content().contentType("image/png"))
		      .andExpect(content().bytes(postBytes));
		mvc.perform(getAs(null, API + "/users/id/" + alice.getId() + "/profile-image/preview"))
		      .andExpect(status().isOk())
		      .andExpect(content().contentType("image/jpeg"))
		      .andExpect(content().bytes(avatarBytes));
	}
}
