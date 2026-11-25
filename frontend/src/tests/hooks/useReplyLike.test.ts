// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("sonner", () => ({ toast: { error: vi.fn() } }));

import { act, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { toast } from "sonner";
import { useReplyLike } from "@/hooks/useReplyLike";
import { gate } from "@/tests/support/gate";
import { renderHookWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

const loggedIn = { auth: { username: "alice001" } };

beforeEach(() => {
  vi.mocked(toast.error).mockClear();
  server.use(
    http.get(api("/comment-reply-likes/comment-reply/7/is-liked"), () =>
      HttpResponse.json(false),
    ),
    http.get(api("/comment-reply-likes/comment-reply/7/like-count"), () =>
      HttpResponse.json(2),
    ),
  );
});

// The same shape as useCommentLike, against the reply-like endpoints.
describe("useReplyLike", () => {
  it("loads whether I liked the reply and its like count", async () => {
    const { result } = renderHookWithProviders(() => useReplyLike(7), loggedIn);

    await waitFor(() => expect(result.current.replyLikeCount).toBe(2));
    expect(result.current.isReplyLiked).toBe(false);
  });

  // Without an id (ReplyCard always has one today; this guards the next
  // caller): no queries (skipToken) and no toggle.
  it("sends nothing at all without a reply id", async () => {
    const recorder = recordRequests();
    const { result } = renderHookWithProviders(
      () => useReplyLike(undefined),
      loggedIn,
    );

    await act(() => result.current.toggleReplyLike());

    expect(recorder.calls).toEqual([]);
  });

  // One toggle per click, and the second click while it's in flight is
  // dropped (counted in requests: the guard's job is to not send).
  it("toggleReplyLike sends one toggle and drops a second click while in flight", async () => {
    // Arrange
    const response = gate();
    server.use(
      http.post(api("/comment-reply-likes/comment-reply/7"), async () => {
        await response.opened;
        return HttpResponse.json(null);
      }),
    );
    const recorder = recordRequests();
    const { result } = renderHookWithProviders(() => useReplyLike(7), loggedIn);

    // Act
    act(() => {
      void result.current.toggleReplyLike();
    });
    expect(result.current.isTogglingReplyLike).toBe(true);
    act(() => {
      void result.current.toggleReplyLike();
    });
    response.open();
    await waitFor(() => expect(result.current.isTogglingReplyLike).toBe(false));

    // Assert
    expect(recorder.calls.filter((call) => call.startsWith("POST"))).toEqual([
      "POST /comment-reply-likes/comment-reply/7",
    ]);
  });

  it("toasts a failed toggle instead of throwing", async () => {
    server.use(
      http.post(api("/comment-reply-likes/comment-reply/7"), () =>
        HttpResponse.json({ message: "Reply not found." }, { status: 404 }),
      ),
    );
    const { result } = renderHookWithProviders(() => useReplyLike(7), loggedIn);

    await act(() =>
      expect(result.current.toggleReplyLike()).resolves.toBeUndefined(),
    );

    expect(toast.error).toHaveBeenCalledWith(
      "Couldn't update your like on this reply.",
      { description: "Reply not found." },
    );
  });
});
