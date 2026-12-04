// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import CancellingRequestsCard from "@/components/follow/cancelling-requests-card";
import { isSettled } from "@/tests/support/cache";
import { aFollowRequest, aPage } from "@/tests/support/fixtures";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// The card on your own following page that lists the requests you sent to
// private accounts and lets you take one back.

const loggedIn = { auth: { username: "alice001" } };

const toBob = aFollowRequest({
  requestId: 42,
  requesterUsername: "alice001",
  targetUsername: "bob002",
});

// What /follow-requests/outgoing answers on each call; the last one repeats
function serveOutgoing(pages: ReturnType<typeof aFollowRequest>[][]) {
  let call = 0;
  server.use(
    http.get(api("/follow-requests/outgoing"), () =>
      HttpResponse.json(aPage(pages[Math.min(call++, pages.length - 1)])),
    ),
    http.delete(api("/follow-requests/cancel/:id"), () =>
      HttpResponse.json(null),
    ),
  );
}

describe("CancellingRequestsCard", () => {
  // With nothing pending the card is left out, not drawn empty.
  it("shows nothing when you have no outgoing requests", async () => {
    // Arrange
    serveOutgoing([[]]);

    // Act
    const { store } = renderWithProviders(<CancellingRequestsCard />, loggedIn);

    // Assert
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(screen.queryByText("Outgoing Requests")).toBeNull();
  });

  // Extended: the list handler answers bob's request first and an empty
  // list on its second call: the second call is the refetch the cancel's
  // invalidation triggers, and the only way the card learns the request is
  // gone (there's no optimistic update). Cancel must send this request's
  // id: the endpoint is by request id, not by username.
  it("Cancel sends the cancel for that request, and the card goes once the list refetches empty", async () => {
    // Arrange
    serveOutgoing([[toBob], []]);
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(
      <CancellingRequestsCard />,
      loggedIn,
    );
    const cancel = await screen.findByRole("button", { name: "Cancel" });
    expect(screen.getByText("bob002")).toBeInTheDocument();
    recorder.clear();

    // Act
    await user.click(cancel);

    // Assert
    await waitFor(() => expect(screen.queryByText("bob002")).toBeNull());
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls).toEqual([
      "DELETE /follow-requests/cancel/42",
      "GET /follow-requests/outgoing",
    ]);
  });
});
