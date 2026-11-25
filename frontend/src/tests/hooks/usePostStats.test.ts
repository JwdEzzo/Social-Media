// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { usePostStats } from "@/hooks/usePostStats";
import { renderHookWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

const loggedIn = { auth: { username: "alice001" } };

describe("usePostStats", () => {
  // Each value comes from its own endpoint; a swapped hook (say, the save
  // count shown as the like count) would put the wrong number under the
  // wrong icon. Distinct values per endpoint catch that.
  it("loads the like, save and comment stats for the post", async () => {
    server.use(
      http.get(api("/post-likes/post/5/is-liked"), () =>
        HttpResponse.json(true),
      ),
      http.get(api("/post-likes/post/5/like-count"), () =>
        HttpResponse.json(11),
      ),
      http.get(api("/post-saves/post/5/is-saved"), () =>
        HttpResponse.json(false),
      ),
      http.get(api("/post-saves/post/5/save-count"), () =>
        HttpResponse.json(22),
      ),
      http.get(api("/comments/post/5/comment-count"), () =>
        HttpResponse.json(33),
      ),
    );

    const { result } = renderHookWithProviders(() => usePostStats(5), loggedIn);

    await waitFor(() =>
      expect(result.current).toEqual({
        isPostLiked: true,
        postLikeCount: 11,
        isPostSaved: false,
        postSaveCount: 22,
        postCommentCount: 33,
      }),
    );
  });

  // ViewPostModal calls it before the post has loaded: five requests for
  // post "undefined" would each 400.
  it("sends nothing without a post id", async () => {
    const recorder = recordRequests();

    const { result } = renderHookWithProviders(
      () => usePostStats(undefined),
      loggedIn,
    );

    expect(recorder.calls).toEqual([]);
    expect(result.current.postLikeCount).toBeUndefined();
  });
});
