import { beforeEach, describe, expect, it } from "vitest";
import { postApi } from "@/api/posts/postApi";
import { postLikesApi } from "@/api/posts/postLikesApi";
import { postSavesApi } from "@/api/posts/postSavesApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { makeTestStore } from "@/tests/support/render";

const e = postLikesApi.endpoints;

beforeEach(() => {
  answerEveryRequest();
});

describe("postLikesApi request shape", () => {
  // PostLikeController's mappings. The toggle is a POST with no body: the
  // server decides like vs unlike from its current state.
  it.each([
    [
      "togglePostLike",
      e.togglePostLike.initiate(5),
      "POST",
      "/post-likes/post/5",
    ],
    [
      "getPostLikeCount",
      e.getPostLikeCount.initiate(5),
      "GET",
      "/post-likes/post/5/like-count",
    ],
    [
      "isPostLiked",
      e.isPostLiked.initiate(5),
      "GET",
      "/post-likes/post/5/is-liked",
    ],
  ] as const)("%s", async (_name, action, method, path) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject({ method, path, body: undefined });
  });
});

describe("togglePostLike cache invalidation", () => {
  // A feed of two posts, each card with its like and save state, plus the
  // profile's liked tab. The heart on post 5 should refresh post 5's like
  // count and state and the liked tab, and nothing else: refetching every
  // card on each like is what the per-post tags are there to avoid.
  it("refetches that post's like count and state and the liked tab only", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      [
        e.getPostLikeCount.initiate(5),
        e.isPostLiked.initiate(5),
        e.getPostLikeCount.initiate(6),
        e.isPostLiked.initiate(6),
        postSavesApi.endpoints.getPostSaveCount.initiate(5),
        postApi.endpoints.getPosts.initiate(),
        postApi.endpoints.getPostsLikedByCurrentUser.initiate(),
        postApi.endpoints.getPostsSavedByCurrentUser.initiate(),
      ],
      e.togglePostLike.initiate(5),
    );

    expect(sent).toBe("POST /post-likes/post/5");
    expect(refetched).toEqual([
      "GET /post-likes/post/5/is-liked",
      "GET /post-likes/post/5/like-count",
      "GET /posts/liked-by-me",
    ]);
  });
});
