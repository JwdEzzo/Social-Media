// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import { isSettled } from "@/tests/support/cache";
import { aCurrentUser } from "@/tests/support/fixtures";
import { renderHookWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

describe("useCurrentUser", () => {
  it("loads the logged-in user from /users/me", async () => {
    const alice = aCurrentUser({ username: "alice001" });
    server.use(http.get(api("/users/me"), () => HttpResponse.json(alice)));
    const recorder = recordRequests();

    const { result } = renderHookWithProviders(useCurrentUser, {
      auth: { username: "alice001" },
    });

    await waitFor(() => expect(result.current.loggedInUser).toEqual(alice));
    expect(result.current.loggedInUsername).toBe("alice001");
    expect(recorder.calls).toEqual(["GET /users/me"]);
  });

  // A logged-out visitor on a public profile: /users/me would answer 401,
  // which is noise at best. The check waits for the store to settle: a
  // query that had been started would be pending in it, so "settled and
  // nothing recorded" means nothing was started.
  it("sends no request while logged out", async () => {
    const recorder = recordRequests();

    const { result, store } = renderHookWithProviders(useCurrentUser);

    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls).toEqual([]);
    expect(result.current.loggedInUser).toBeUndefined();
    expect(result.current.loggedInUsername).toBeNull();
  });

  // isMe decides /me vs /users/<name> and whether a profile shows Edit or
  // Follow. It compares against the auth slice, so it works before
  // /users/me has loaded. A logged-out visitor is never "me", not even for
  // a missing username: the rows with no viewer catch a comparison that
  // would treat "no name" as a match.
  it.each([
    ["alice001", "alice001", true],
    ["alice001", "bob002", false],
    ["alice001", undefined, false],
    [undefined, "alice001", false],
    [undefined, undefined, false],
  ])(
    "isMe for viewer %s and username %s is %s",
    async (viewer, username, expected) => {
      server.use(
        http.get(api("/users/me"), () => HttpResponse.json(aCurrentUser())),
      );

      const { result, store } = renderHookWithProviders(
        useCurrentUser,
        viewer ? { auth: { username: viewer } } : {},
      );

      expect(result.current.isMe(username)).toBe(expected);
      // Let /users/me land before msw's handlers are reset
      await waitFor(() => expect(isSettled(store)).toBe(true));
    },
  );
});
