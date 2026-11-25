// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import IncomingRequestsCard from "@/components/custom/incoming-request-card";
import { AccountStatus } from "@/types/enums";
import { isSettled } from "@/tests/support/cache";
import { aCurrentUser, aFollowRequest, aPage } from "@/tests/support/fixtures";
import { gate } from "@/tests/support/gate";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// The card on your own followers page that lists who asked to follow you.
// Only a private account gets requests (a follow on a public one is
// immediate), so the card shows only for a private account.

const loggedIn = { auth: { username: "alice001" } };

const requests = [
  aFollowRequest({ requestId: 42, requesterUsername: "bob002" }),
  aFollowRequest({ requestId: 43, requesterUsername: "carol003" }),
];

// alice001 with `accountStatus` and two incoming requests. Accept and
// Decline wait for `held` when one is given.
function serveRequests(accountStatus: AccountStatus, held?: Promise<void>) {
  async function handleAnswer() {
    await held;
    return HttpResponse.json(null);
  }
  server.use(
    http.get(api("/users/me"), () =>
      HttpResponse.json(aCurrentUser({ username: "alice001", accountStatus })),
    ),
    http.get(api("/follow-requests/incoming"), () =>
      HttpResponse.json(aPage(requests)),
    ),
    http.get(api("/follow-requests/incoming/count"), () =>
      HttpResponse.json(requests.length),
    ),
    http.put(api("/follow-requests/accept/:id"), handleAnswer),
    http.put(api("/follow-requests/decline/:id"), handleAnswer),
  );
}

describe("IncomingRequestsCard", () => {
  // A public account has no requests to answer; a card there would be an
  // empty box (or show stale requests the server already auto-accepted).
  it("shows nothing on a public account", async () => {
    // Arrange
    serveRequests(AccountStatus.PUBLIC);

    // Act
    const { store } = renderWithProviders(<IncomingRequestsCard />, loggedIn);

    // Assert
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(screen.queryByText("Incoming Requests")).toBeNull();
    expect(screen.queryByText("bob002")).toBeNull();
  });

  // Extended: the rows have no accessible name of their own (a UserRow is
  // plain divs), so a row's buttons are picked by position: the card keeps
  // the server's order, so the first Accept is bob's (request 42) and the
  // second is carol's (43). The response is held by a gate, so the test can
  // look at the buttons while the accept is in flight: only bob's row is
  // locked (both its buttons, they share one guard), carol's stays usable.
  it("Accept sends that request's accept and disables only that row while it runs", async () => {
    // Arrange
    const response = gate();
    serveRequests(AccountStatus.PRIVATE, response.opened);
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(
      <IncomingRequestsCard />,
      loggedIn,
    );
    const accepts = await screen.findAllByRole("button", { name: "Accept" });
    const declines = screen.getAllByRole("button", { name: "Decline" });
    recorder.clear();

    // Act
    await user.click(accepts[0]);

    // Assert: while it runs
    expect(recorder.calls).toEqual(["PUT /follow-requests/accept/42"]);
    expect(accepts[0]).toBeDisabled();
    expect(declines[0]).toBeDisabled();
    expect(accepts[1]).toBeEnabled();
    expect(declines[1]).toBeEnabled();

    // Assert: released once it's answered
    response.open();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(screen.getAllByRole("button", { name: "Accept" })[0]).toBeEnabled();
  });

  // Decline goes to its own endpoint with that row's request id; sending
  // the accept (or bob's id for carol's row) would let the wrong person in.
  it("Decline sends that request's decline", async () => {
    // Arrange
    serveRequests(AccountStatus.PRIVATE);
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(
      <IncomingRequestsCard />,
      loggedIn,
    );
    const declines = await screen.findAllByRole("button", { name: "Decline" });
    recorder.clear();

    // Act
    await user.click(declines[1]);

    // Assert
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls.filter((call) => !call.startsWith("GET"))).toEqual([
      "PUT /follow-requests/decline/43",
    ]);
  });
});
