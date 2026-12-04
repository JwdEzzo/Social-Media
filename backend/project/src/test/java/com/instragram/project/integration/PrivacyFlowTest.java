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
 * A private account's content through every read endpoint, one row per kind of viewer: lower
 * layers prove the visibility rule, only here must each endpoint use it. Lists drop the post
 * (200), single items and their counts are 403, and authenticated-only paths give anonymous 401.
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
	 * The post lists and the post by id: owner and follower see alice's post, everyone else gets a
	 * 403 or a list without it. carol's public post is in every list, so a missing post never comes
	 * from an empty answer.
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
	 * The logged-in feeds: only bob, the follower, gets alice's post. Catches a feed without the
	 * visibility clause, or one that counts a PENDING request as a follow. Not run for OWNER (her
	 * own posts are excluded by design) or ANONYMOUS (401, pinned in {@code SecurityAccessTest}).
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
	 * The comments and replies under alice's post: visible to owner and follower, 403 for everyone
	 * else. Anonymous gets the 403 too: both are public GETs, so it comes from
	 * {@code requireCanView}.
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
	 * The six counts under alice's post: 1 for owner and follower, 403 for everyone else. Counts
	 * leak too: "this private post has a comment" tells a stranger the account is active.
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
	 * Who liked alice's post, her followers and her following: as private as the posts. Owner and
	 * follower see bob, carol and dave get 403, anonymous 401. Catches a likers list that checks the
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
	 * The profile header counts are public even for a private account, by design, as on Instagram.
	 * Pinned so that closing them is a decision, not an accident.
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
	 * erin goes private over HTTP after carol and bob liked and saved her post: carol loses the post
	 * and both tabs, bob keeps them. The rows stay on purpose, so going public again restores them.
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
	 * Known decision: a private account's images are served anonymously, since {@code <img src>}
	 * sends no token. Closing this needs signed or cookie-authed image URLs on the frontend first.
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
