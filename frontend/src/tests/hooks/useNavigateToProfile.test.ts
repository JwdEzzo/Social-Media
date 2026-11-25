// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from "vitest";
import { act, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { useNavigateToProfile } from "@/hooks/useNavigateToProfile";
import { isSettled } from "@/tests/support/cache";
import { aCurrentUser } from "@/tests/support/fixtures";
import { startAt } from "@/tests/support/location-probe";
import { renderHookWithProviders } from "@/tests/support/render";
import { api, server } from "@/tests/support/server";

// The hook reads useCurrentUser, which loads /users/me for a logged-in viewer
beforeEach(() => {
  server.use(
    http.get(api("/users/me"), () =>
      HttpResponse.json(aCurrentUser({ username: "alice001" })),
    ),
  );
});

describe("useNavigateToProfile", () => {
  // /me is the editable own profile; /users/<name> for yourself would show
  // your own page with a Follow button (UserProfilePage redirects, but only
  // after a render).
  it.each([
    ["yourself", { username: "alice001" }, "alice001", "at /me"],
    ["another user", { username: "alice001" }, "bob002", "at /users/bob002"],
    // /me is a protected route: a logged-out visitor must get the public
    // profile, even for a name that matches nothing in the auth slice
    ["anyone, logged out", undefined, "alice001", "at /users/alice001"],
  ])("opens the right route for %s", async (_, auth, username, landed) => {
    const { result, store } = renderHookWithProviders(useNavigateToProfile, {
      ...startAt,
      auth,
    });

    act(() => result.current(username));

    expect(await screen.findByText(landed)).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
  });

  // Callers pass router state (e.g. the page the profile was opened from)
  // for the Back button; dropping it would send Back to the wrong place.
  it("passes the navigate options through", async () => {
    const { result, store } = renderHookWithProviders(useNavigateToProfile, {
      ...startAt,
      auth: { username: "alice001" },
    });

    act(() => result.current("bob002", { state: { from: "/explore" } }));

    expect(
      await screen.findByText('at /users/bob002 with {"from":"/explore"}'),
    ).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
  });
});
