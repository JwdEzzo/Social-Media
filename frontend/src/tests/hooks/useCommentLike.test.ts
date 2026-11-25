// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("sonner", () => ({ toast: { error: vi.fn() } }));

import { act, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { toast } from "sonner";
import { useCommentLike } from "@/hooks/useCommentLike";
import { gate } from "@/tests/support/gate";
import { renderHookWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

const loggedIn = { auth: { username: "alice001" } };

beforeEach(() => {
  vi.mocked(toast.error).mockClear();
  server.use(
    http.get(api("/comment-likes/comment/10/is-liked"), () =>
      HttpResponse.json(true),
    ),
    http.get(api("/comment-likes/comment/10/like-count"), () =>
      HttpResponse.json(3),
    ),
  );
});

describe("useCommentLike", () => {
  // The heart and the count on a CommentCard come from these two values.
  it("loads whether I liked the comment and its like count", async () => {
    const { result } = renderHookWithProviders(
      () => useCommentLike(10),
      loggedIn,
    );

    await waitFor(() => expect(result.current.commentLikeCount).toBe(3));
    expect(result.current.isCommentLiked).toBe(true);
  });

  // The hook takes undefined the way usePostStats does for ViewPostModal's
  // loading post. CommentCard always has an id today, so this guards the
  // next caller: no queries for comment "undefined" (skipToken), and no
  // toggle either.
  it("sends nothing at all without a comment id", async () => {
    const recorder = recordRequests();
    const { result } = renderHookWithProviders(
      () => useCommentLike(undefined),
      loggedIn,
    );

    await act(() => result.current.toggleCommentLike());

    expect(recorder.calls).toEqual([]);
    expect(result.current.commentLikeCount).toBeUndefined();
  });

  it("toggleCommentLike sends one toggle for that comment", async () => {
    server.use(
      http.post(api("/comment-likes/comment/10"), () =>
        HttpResponse.json(null),
      ),
    );
    const { result } = renderHookWithProviders(
      () => useCommentLike(10),
      loggedIn,
    );
    await waitFor(() => expect(result.current.commentLikeCount).toBe(3));
    const recorder = recordRequests();

    await act(() => result.current.toggleCommentLike());

    // the toggle, then the refetches its invalidation causes
    expect(recorder.calls[0]).toBe("POST /comment-likes/comment/10");
    expect(
      recorder.calls.filter((call) => call.startsWith("POST")),
    ).toHaveLength(1);
  });

  // Same guard as usePostActions: a second click after the re-render is
  // dropped while the first toggle is in flight. Counted in requests, since
  // the guard's job is to not send.
  it("a second click while the toggle is in flight sends nothing", async () => {
    // Arrange
    const response = gate();
    server.use(
      http.post(api("/comment-likes/comment/10"), async () => {
        await response.opened;
        return HttpResponse.json(null);
      }),
    );
    const recorder = recordRequests();
    const { result } = renderHookWithProviders(
      () => useCommentLike(10),
      loggedIn,
    );

    // Act
    act(() => {
      void result.current.toggleCommentLike();
    });
    expect(result.current.isTogglingCommentLike).toBe(true);
    act(() => {
      void result.current.toggleCommentLike();
    });
    response.open();
    await waitFor(() =>
      expect(result.current.isTogglingCommentLike).toBe(false),
    );

    // Assert
    expect(recorder.calls.filter((call) => call.startsWith("POST"))).toEqual([
      "POST /comment-likes/comment/10",
    ]);
  });

  it("toasts a failed toggle instead of throwing", async () => {
    server.use(
      http.post(api("/comment-likes/comment/10"), () =>
        HttpResponse.json({ message: "Comment not found." }, { status: 404 }),
      ),
    );
    const { result } = renderHookWithProviders(
      () => useCommentLike(10),
      loggedIn,
    );

    await act(() =>
      expect(result.current.toggleCommentLike()).resolves.toBeUndefined(),
    );

    expect(toast.error).toHaveBeenCalledWith(
      "Couldn't update your like on this comment.",
      { description: "Comment not found." },
    );
  });
});
