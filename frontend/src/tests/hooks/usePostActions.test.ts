// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("sonner", () => ({ toast: { error: vi.fn() } }));

import { act, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { toast } from "sonner";
import { usePostActions } from "@/hooks/usePostActions";
import { gate } from "@/tests/support/gate";
import { renderHookWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

const loggedIn = { auth: { username: "alice001" } };

beforeEach(() => {
  vi.mocked(toast.error).mockClear();
});

// No optimistic updates: the heart and counts change when invalidated queries
// refetch (the API tests pin those). The hook's job: one request per click,
// none while in flight, a toast on failure.
describe("usePostActions", () => {
  it.each([
    ["handleTogglePostLike", "POST /post-likes/post/5"],
    ["handleToggleSavePost", "POST /post-saves/post/5"],
  ] as const)("%s sends one toggle for that post", async (handler, call) => {
    server.use(http.post(api("/*"), () => HttpResponse.json(null)));
    const recorder = recordRequests();
    const { result } = renderHookWithProviders(usePostActions, loggedIn);

    await act(() => result.current[handler](5));

    expect(recorder.calls).toEqual([call]);
    expect(toast.error).not.toHaveBeenCalled();
  });

  // The flag is what the cards read to show a disabled cursor; it must
  // cover the whole round trip, not flip back before the response.
  it("isTogglingPostLike is true while the like is in flight", async () => {
    // Arrange: hold the response open until the test lets it through
    const response = gate();
    server.use(
      http.post(api("/post-likes/post/5"), async () => {
        await response.opened;
        return HttpResponse.json(null);
      }),
    );
    const { result } = renderHookWithProviders(usePostActions, loggedIn);

    // Act
    act(() => {
      void result.current.handleTogglePostLike(5);
    });

    // Assert
    expect(result.current.isTogglingPostLike).toBe(true);
    response.open();
    await waitFor(() => expect(result.current.isTogglingPostLike).toBe(false));
  });

  // A second click is a new event, and the hook has re-rendered with
  // isTogglingPostLike true, so the guard drops it. Counted in requests: two
  // toggles would like and immediately unlike.
  it("a second click while the like is in flight sends nothing", async () => {
    // Arrange
    const response = gate();
    server.use(
      http.post(api("/post-likes/post/5"), async () => {
        await response.opened;
        return HttpResponse.json(null);
      }),
    );
    const recorder = recordRequests();
    const { result } = renderHookWithProviders(usePostActions, loggedIn);

    // Act: two clicks, each its own render
    act(() => {
      void result.current.handleTogglePostLike(5);
    });
    act(() => {
      void result.current.handleTogglePostLike(5);
    });
    response.open();
    await waitFor(() => expect(result.current.isTogglingPostLike).toBe(false));

    // Assert
    expect(recorder.calls).toEqual(["POST /post-likes/post/5"]);
  });

  // Pinned as it is: the guard reads isTogglingPostLike from the last render,
  // so two calls before a re-render both go out (usePendingIds uses a ref for
  // this). Not reachable from the cards.
  it("two calls in the same render both send", async () => {
    server.use(http.post(api("/*"), () => HttpResponse.json(null)));
    const recorder = recordRequests();
    const { result } = renderHookWithProviders(usePostActions, loggedIn);

    await act(async () => {
      const { handleTogglePostLike } = result.current;
      await Promise.all([handleTogglePostLike(5), handleTogglePostLike(5)]);
    });

    expect(recorder.calls).toEqual([
      "POST /post-likes/post/5",
      "POST /post-likes/post/5",
    ]);
  });

  // A failed toggle must not surface as an unhandled rejection from a click
  // handler; the user gets a toast and the heart stays as the server has it.
  it.each([
    [
      "handleTogglePostLike",
      "/post-likes/post/5",
      "Couldn't update your like.",
    ],
    [
      "handleToggleSavePost",
      "/post-saves/post/5",
      "Couldn't update your saved posts.",
    ],
  ] as const)(
    "%s toasts a failure instead of throwing",
    async (handler, path, title) => {
      server.use(
        http.post(api(path), () =>
          HttpResponse.json({ message: "Post not found." }, { status: 404 }),
        ),
      );
      const { result } = renderHookWithProviders(usePostActions, loggedIn);

      await act(() =>
        expect(result.current[handler](5)).resolves.toBeUndefined(),
      );

      expect(toast.error).toHaveBeenCalledWith(title, {
        description: "Post not found.",
      });
    },
  );
});
