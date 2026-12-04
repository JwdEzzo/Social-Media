import { beforeEach, describe, expect, it } from "vitest";
import { commentRepliesApi } from "@/api/comments/commentRepliesApi";
import { commentReplyLikesApi } from "@/api/comments/commentReplyLikesApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { makeTestStore } from "@/tests/support/render";

const e = commentReplyLikesApi.endpoints;

beforeEach(() => {
  answerEveryRequest();
});

describe("commentReplyLikesApi request shape", () => {
  // CommentReplyLikeController's mappings; the toggle is a body-less POST.
  it.each([
    [
      "toggleReplyLike",
      e.toggleReplyLike.initiate(7),
      "POST",
      "/comment-reply-likes/comment-reply/7",
    ],
    [
      "getReplyLikeCount",
      e.getReplyLikeCount.initiate(7),
      "GET",
      "/comment-reply-likes/comment-reply/7/like-count",
    ],
    [
      "isReplyLiked",
      e.isReplyLiked.initiate(7),
      "GET",
      "/comment-reply-likes/comment-reply/7/is-liked",
    ],
  ] as const)("%s", async (_name, action, method, path) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject({ method, path, body: undefined });
  });
});

describe("toggleReplyLike cache invalidation", () => {
  // An open thread with replies 7 and 8, each with its heart and count.
  const mounted = () => [
    e.getReplyLikeCount.initiate(7),
    e.isReplyLiked.initiate(7),
    e.getReplyLikeCount.initiate(8),
    e.isReplyLiked.initiate(8),
    commentRepliesApi.endpoints.getRepliesByCommentId.initiate({
      commentId: 10,
    }),
  ];

  // The liked reply's heart and count must update; without this the like
  // goes through but the UI keeps showing the old state.
  it("refetches the liked reply's like count and state", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      mounted(),
      e.toggleReplyLike.initiate(7),
    );

    expect(sent).toBe("POST /comment-reply-likes/comment-reply/7");
    expect(refetched).toEqual(
      expect.arrayContaining([
        "GET /comment-reply-likes/comment-reply/7/is-liked",
        "GET /comment-reply-likes/comment-reply/7/like-count",
      ]),
    );
    expect(refetched).not.toContain("GET /comment-replies/comment/10");
  });

  // Tagged by reply id, like comment and post likes: liking reply 7 must
  // not refetch reply 8's count and state (two requests per visible reply
  // per click).
  it("refetches only the liked reply's like count and state", async () => {
    const { refetched } = await refetchesAfter(
      makeTestStore(),
      mounted(),
      e.toggleReplyLike.initiate(7),
    );

    expect(refetched).toEqual([
      "GET /comment-reply-likes/comment-reply/7/is-liked",
      "GET /comment-reply-likes/comment-reply/7/like-count",
    ]);
  });
});
