import { beforeEach, describe, expect, it } from "vitest";
import { commentApi } from "@/api/comments/commentApi";
import { commentLikesApi } from "@/api/comments/commentLikesApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { makeTestStore } from "@/tests/support/render";

const e = commentLikesApi.endpoints;

beforeEach(() => {
  answerEveryRequest();
});

describe("commentLikesApi request shape", () => {
  // CommentLikeController's mappings; the toggle is a body-less POST.
  it.each([
    [
      "toggleCommentLike",
      e.toggleCommentLike.initiate(10),
      "POST",
      "/comment-likes/comment/10",
    ],
    [
      "getCommentLikeCount",
      e.getCommentLikeCount.initiate(10),
      "GET",
      "/comment-likes/comment/10/like-count",
    ],
    [
      "isCommentLiked",
      e.isCommentLiked.initiate(10),
      "GET",
      "/comment-likes/comment/10/is-liked",
    ],
  ] as const)("%s", async (_name, action, method, path) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject({ method, path, body: undefined });
  });
});

describe("toggleCommentLike cache invalidation", () => {
  // A comment section shows a heart and count per comment. Liking comment 10
  // refreshes only comment 10's: refetching every comment's count on each
  // like is what the per-id tags avoid. The comment list itself stays.
  it("refetches that comment's like count and state only", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      [
        e.getCommentLikeCount.initiate(10),
        e.isCommentLiked.initiate(10),
        e.getCommentLikeCount.initiate(11),
        e.isCommentLiked.initiate(11),
        commentApi.endpoints.getCommentsByPostId.initiate({ postId: 5 }),
      ],
      e.toggleCommentLike.initiate(10),
    );

    expect(sent).toBe("POST /comment-likes/comment/10");
    expect(refetched).toEqual([
      "GET /comment-likes/comment/10/is-liked",
      "GET /comment-likes/comment/10/like-count",
    ]);
  });
});
