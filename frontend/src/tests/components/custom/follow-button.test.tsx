// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import FollowButton from "@/components/custom/follow-button";
import { isSettled } from "@/tests/support/cache";
import { gate } from "@/tests/support/gate";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// Which label shows for which status is getFollowButtonState's job (pinned
// in follow-button-state.test.ts). These tests check the wiring: the status
// comes from the two queries, a click sends the request the state names,
// and hovering a pending request turns it into Cancel.

const loggedIn = { auth: { username: "alice001" } };

// alice's follow status for bob002. `pendingIds` are what
// /follows/pending-request/bob002 answers on each call (0 = no request); the
// last one repeats.
function serveStatus({
  followed = false,
  pendingIds = [0],
}: { followed?: boolean; pendingIds?: number[] } = {}) {
  let call = 0;
  server.use(
    http.get(api("/follows/already-follows/bob002"), () =>
      HttpResponse.json(followed),
    ),
    http.get(api("/follows/pending-request/bob002"), () =>
      HttpResponse.json(pendingIds[Math.min(call++, pendingIds.length - 1)]),
    ),
    http.post(api("/follows/following/bob002"), () => HttpResponse.json(null)),
    http.delete(api("/follow-requests/cancel/:id"), () =>
      HttpResponse.json(null),
    ),
  );
}

describe("FollowButton", () => {
  // Extended: bob is private, so following him creates a request rather
  // than a follow. The pending-request handler answers 0 on its first call
  // and 42 on the second: the second call is the refetch that the toggle's
  // invalidation triggers, and it's the only way the button learns about
  // the request (there's no optimistic update).
  it("Follow sends the toggle, and the refetched pending request shows Pending", async () => {
    // Arrange
    serveStatus({ pendingIds: [0, 42] });
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(
      <FollowButton username="bob002" />,
      loggedIn,
    );
    const follow = await screen.findByRole("button", { name: "Follow" });
    recorder.clear();

    // Act
    await user.click(follow);

    // Assert
    expect(
      await screen.findByRole("button", { name: "Pending" }),
    ).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(
      recorder.calls.filter((call) => !call.startsWith("GET")),
    ).toEqual(["POST /follows/following/bob002"]);
  });

  // Cancel must send the id of *this* pending request; the cancel endpoint
  // is by request id, so a wrong id cancels nothing (or someone else's).
  it("hovering Pending shows Cancel, and clicking sends the cancel for that request", async () => {
    // Arrange
    serveStatus({ pendingIds: [42, 0] });
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(
      <FollowButton username="bob002" />,
      loggedIn,
    );
    const button = await screen.findByRole("button", { name: "Pending" });
    recorder.clear();

    // step: hover turns it into Cancel
    await user.hover(button);
    expect(button).toHaveAccessibleName("Cancel");

    // step: click cancels request 42; the refetch says there's none left
    await user.click(button);
    expect(
      await screen.findByRole("button", { name: "Follow" }),
    ).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(
      recorder.calls.filter((call) => !call.startsWith("GET")),
    ).toEqual(["DELETE /follow-requests/cancel/42"]);
  });

  // Until both status queries answer, the button can't know whether a
  // click means follow, unfollow or cancel, so it must not take one.
  it("is disabled while the follow status loads", async () => {
    // Arrange: the followed status waits for the test
    const status = gate();
    serveStatus();
    server.use(
      http.get(api("/follows/already-follows/bob002"), async () => {
        await status.opened;
        return HttpResponse.json(false);
      }),
    );

    // Act
    renderWithProviders(<FollowButton username="bob002" />, loggedIn);

    // Assert
    expect(screen.getByRole("button")).toBeDisabled();
    status.open();
    expect(await screen.findByRole("button", { name: "Follow" })).toBeEnabled();
  });
});
