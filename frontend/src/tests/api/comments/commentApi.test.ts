import { beforeEach, describe, expect, it } from "vitest";
import { commentApi } from "@/api/comments/commentApi";
import { commentLikesApi } from "@/api/comments/commentLikesApi";
import { commentRepliesApi } from "@/api/comments/commentRepliesApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { makeTestStore } from "@/tests/support/render";

const e = commentApi.endpoints;

beforeEach(() => {
  answerEveryRequest();
});

describe("commentApi request shape", () => {
  // CommentController's mappings and WriteCommentRequest / EditCommentRequest.
  // Comments read oldest first (createdAt,asc), unlike posts: a desc sort
  // would put new comments at the top of page 0 and shuffle the pages.
  it.each([
    [
      "createComment",
      e.createComment.initiate({ content: "Hi", postId: 5 }),
      {
        method: "POST",
        path: "/comments/create-comment",
        body: { content: "Hi", postId: 5 },
      },
    ],
    [
      "getCommentsByPostId",
      e.getCommentsByPostId.initiate({ postId: 5 }),
      {
        method: "GET",
        path: "/comments/post/5",
        query: { page: "0", size: "10", sort: "createdAt,asc" },
      },
    ],
    [
      "getPostCommentCount",
      e.getPostCommentCount.initiate(5),
      { method: "GET", path: "/comments/post/5/comment-count" },
    ],
    [
      "editComment",
      e.editComment.initiate({ commentId: 10, content: "Edited" }),
      {
        method: "PUT",
        path: "/comments/edit-comment/10",
        body: { content: "Edited" },
      },
    ],
    [
      "deleteComment",
      e.deleteComment.initiate(10),
      {
        method: "DELETE",
        path: "/comments/delete-comment/10",
        body: undefined,
      },
    ],
  ] as const)("%s", async (_name, action, expected) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject(expected);
  });
});

describe("commentApi cache invalidation", () => {
  // Two posts' comment sections and counts, plus one comment's like count
  // and reply thread.
  const mounted = () => [
    e.getCommentsByPostId.initiate({ postId: 5 }),
    e.getCommentsByPostId.initiate({ postId: 6 }),
    e.getPostCommentCount.initiate(5),
    e.getPostCommentCount.initiate(6),
    commentLikesApi.endpoints.getCommentLikeCount.initiate(10),
    commentRepliesApi.endpoints.getRepliesByCommentId.initiate({
      commentId: 10,
    }),
    commentRepliesApi.endpoints.getCommentReplyCount.initiate(10),
  ];

  // Every comment query also provides { Comment, LIST }, and every comment
  // mutation invalidates it, so all three refetch every comment section and
  // count on screen, post 6's included. Comment likes and replies are other
  // tag types and must stay: a refetched reply thread would collapse the
  // pages the user had loaded.
  it.each([
    [
      "createComment",
      e.createComment.initiate({ content: "Hi", postId: 5 }),
      "POST /comments/create-comment",
    ],
    [
      "editComment",
      e.editComment.initiate({ commentId: 10, content: "Edited" }),
      "PUT /comments/edit-comment/10",
    ],
    [
      "deleteComment",
      e.deleteComment.initiate(10),
      "DELETE /comments/delete-comment/10",
    ],
  ] as const)(
    "%s refetches the comment sections and counts, not likes or replies",
    async (_name, mutation, expectedSent) => {
      const { sent, refetched } = await refetchesAfter(
        makeTestStore(),
        mounted(),
        mutation,
      );

      expect(sent).toBe(expectedSent);
      expect(refetched).toEqual([
        "GET /comments/post/5",
        "GET /comments/post/5/comment-count",
        "GET /comments/post/6",
        "GET /comments/post/6/comment-count",
      ]);
    },
  );
});
