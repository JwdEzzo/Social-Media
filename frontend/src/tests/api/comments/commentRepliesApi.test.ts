import { beforeEach, describe, expect, it } from "vitest";
import { http, HttpResponse } from "msw";
import { commentApi } from "@/api/comments/commentApi";
import { commentRepliesApi } from "@/api/comments/commentRepliesApi";
import { commentReplyLikesApi } from "@/api/comments/commentReplyLikesApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { aPage, aReply } from "@/tests/support/fixtures";
import { makeTestStore } from "@/tests/support/render";
import { api, server } from "@/tests/support/server";

const e = commentRepliesApi.endpoints;

beforeEach(() => {
  answerEveryRequest();
});

describe("commentRepliesApi request shape", () => {
  // CommentReplyController's mappings and WriteReplyRequest / EditReplyRequest.
  // Replies read oldest first, like comments.
  it.each([
    [
      "createReply",
      e.createReply.initiate({ content: "Hi", commentId: 10 }),
      {
        method: "POST",
        path: "/comment-replies/create-reply",
        body: { content: "Hi", commentId: 10 },
      },
    ],
    [
      "getRepliesByCommentId",
      e.getRepliesByCommentId.initiate({ commentId: 10 }),
      {
        method: "GET",
        path: "/comment-replies/comment/10",
        query: { page: "0", size: "10", sort: "createdAt,asc" },
      },
    ],
    [
      "getCommentReplyCount",
      e.getCommentReplyCount.initiate(10),
      { method: "GET", path: "/comment-replies/comment/10/reply-count" },
    ],
    [
      "editReply",
      e.editReply.initiate({ replyId: 7, content: "Edited" }),
      {
        method: "PUT",
        path: "/comment-replies/edit-reply/7",
        body: { content: "Edited" },
      },
    ],
    [
      // commentId only picks the cache tags; it isn't sent
      "deleteReply",
      e.deleteReply.initiate({ replyId: 7, commentId: 10 }),
      {
        method: "DELETE",
        path: "/comment-replies/delete-reply/7",
        body: undefined,
      },
    ],
  ] as const)("%s", async (_name, action, expected) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject(expected);
  });
});

describe("commentRepliesApi cache invalidation", () => {
  // Two open reply threads: comment 10's holds reply 7, comment 11's holds
  // reply 8. The per-reply tags come from the loaded pages, so the threads
  // must actually contain those replies.
  beforeEach(() => {
    server.use(
      http.get(api("/comment-replies/comment/10"), () =>
        HttpResponse.json(aPage([aReply({ id: 7 })])),
      ),
      http.get(api("/comment-replies/comment/11"), () =>
        HttpResponse.json(aPage([aReply({ id: 8 })])),
      ),
    );
  });

  const mounted = () => [
    e.getRepliesByCommentId.initiate({ commentId: 10 }),
    e.getRepliesByCommentId.initiate({ commentId: 11 }),
    e.getCommentReplyCount.initiate(10),
    e.getCommentReplyCount.initiate(11),
    commentApi.endpoints.getCommentsByPostId.initiate({ postId: 5 }),
    commentReplyLikesApi.endpoints.getReplyLikeCount.initiate(7),
  ];

  // A new reply under comment 10 changes that thread and its "View replies
  // (n)" count only. Comment 11's thread must not refetch: that would reset
  // the pages its reader had loaded.
  it("createReply refetches that comment's thread and reply count only", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      mounted(),
      e.createReply.initiate({ content: "Hi", commentId: 10 }),
    );

    expect(sent).toBe("POST /comment-replies/create-reply");
    expect(refetched).toEqual([
      "GET /comment-replies/comment/10",
      "GET /comment-replies/comment/10/reply-count",
    ]);
  });

  // editReply only knows the reply id. The thread containing reply 7 is
  // found through the per-reply tag its loaded page provides; the count
  // doesn't change on an edit.
  it("editReply refetches the thread containing the reply, and no count", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      mounted(),
      e.editReply.initiate({ replyId: 7, content: "Edited" }),
    );

    expect(sent).toBe("PUT /comment-replies/edit-reply/7");
    expect(refetched).toEqual(["GET /comment-replies/comment/10"]);
  });

  it("deleteReply refetches the parent comment's thread and reply count only", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      mounted(),
      e.deleteReply.initiate({ replyId: 7, commentId: 10 }),
    );

    expect(sent).toBe("DELETE /comment-replies/delete-reply/7");
    expect(refetched).toEqual([
      "GET /comment-replies/comment/10",
      "GET /comment-replies/comment/10/reply-count",
    ]);
  });
});
