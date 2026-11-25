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

const e = postSavesApi.endpoints;

beforeEach(() => {
  answerEveryRequest();
});

describe("postSavesApi request shape", () => {
  // PostSaveController's mappings; the toggle is a body-less POST.
  it.each([
    [
      "togglePostSave",
      e.togglePostSave.initiate(5),
      "POST",
      "/post-saves/post/5",
    ],
    [
      "isPostSaved",
      e.isPostSaved.initiate(5),
      "GET",
      "/post-saves/post/5/is-saved",
    ],
    [
      "getPostSaveCount",
      e.getPostSaveCount.initiate(5),
      "GET",
      "/post-saves/post/5/save-count",
    ],
  ] as const)("%s", async (_name, action, method, path) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject({ method, path, body: undefined });
  });
});

describe("togglePostSave cache invalidation", () => {
  // The bookmark on post 5 refreshes post 5's save state and count and the
  // profile's saved tab. Its like state and the liked tab are a different
  // tag type, so a save must not refetch them (and vice versa, in
  // postLikesApi.test.ts).
  it("refetches that post's save state and count and the saved tab only", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      [
        e.isPostSaved.initiate(5),
        e.getPostSaveCount.initiate(5),
        e.isPostSaved.initiate(6),
        postLikesApi.endpoints.isPostLiked.initiate(5),
        postApi.endpoints.getPosts.initiate(),
        postApi.endpoints.getPostsLikedByCurrentUser.initiate(),
        postApi.endpoints.getPostsSavedByCurrentUser.initiate(),
      ],
      e.togglePostSave.initiate(5),
    );

    expect(sent).toBe("POST /post-saves/post/5");
    expect(refetched).toEqual([
      "GET /post-saves/post/5/is-saved",
      "GET /post-saves/post/5/save-count",
      "GET /posts/saved-by-me",
    ]);
  });
});
