// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import NotificationPage from "@/Pages/NotificationPages/NotificationPage";
import type { NotificationResponse } from "@/types/response-types";
import { isSettled } from "@/tests/support/cache";
import {
  aCurrentUser,
  aNotification,
  aPage,
  aUser,
} from "@/tests/support/fixtures";
import { startAt } from "@/tests/support/location-probe";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// The notifications page shows which notifications are unread (a dot
// labelled "Unread"), offers "Mark all as read" while any loaded one is
// unread, and opens the sender's profile on a click, marking an unread one
// read first. Which requests a mark refetches is notificationApi's job
// (notificationApi.test.ts); what opening does in order is
// useOpenNotification's (useOpenNotification.test.ts).

const loggedIn = { ...startAt, auth: { username: "alice001" } };

const fromBob = (overrides: Partial<NotificationResponse> = {}) =>
  aNotification({
    id: 7,
    sender: aUser({ id: 2, username: "bob002" }),
    ...overrides,
  });
const fromCarol = (overrides: Partial<NotificationResponse> = {}) =>
  aNotification({
    id: 8,
    sender: aUser({ id: 3, username: "carol003" }),
    ...overrides,
  });

// What GET /notifications answers on each call (the last one repeats), and
// the marks. `unknown[]` so the B50 test can pass today's wire shape.
function serveNotifications(lists: unknown[][]) {
  let call = 0;
  server.use(
    http.get(api("/users/me"), () =>
      HttpResponse.json(aCurrentUser({ username: "alice001" })),
    ),
    http.get(api("/notifications"), () =>
      HttpResponse.json(aPage(lists[Math.min(call++, lists.length - 1)])),
    ),
    http.put(api("/notifications/mark-as-read/:id"), () =>
      HttpResponse.json(null),
    ),
    http.put(api("/notifications/mark-all-as-read"), () =>
      HttpResponse.json(null),
    ),
  );
}

describe("NotificationPage: read state", () => {
  // A dot on a read notification, or none on an unread one, is the whole
  // bug class B50 belongs to. The button follows `some`: a read notification
  // listed first must not hide it while an unread one is further down.
  it.each([
    ["one unread", [fromBob()], 1, true],
    ["one read", [fromBob({ isRead: true })], 0, false],
    ["read, then unread", [fromCarol({ isRead: true }), fromBob()], 1, true],
  ])(
    "%s: marks only the unread rows, and shows Mark all as read only while one is unread",
    async (_, notifications, unreadDots, showsMarkAll) => {
      // Arrange
      serveNotifications([notifications]);

      // Act
      renderWithProviders(<NotificationPage />, loggedIn);

      // Assert
      expect(await screen.findByText("bob002")).toBeInTheDocument();
      expect(screen.queryAllByLabelText("Unread")).toHaveLength(unreadDots);
      expect(
        screen.queryAllByRole("button", { name: "Mark all as read" }),
      ).toHaveLength(showsMarkAll ? 1 : 0);
    },
  );

  // Extended: the list handler answers bob's unread notification first and
  // the same one read on its second call: the second call is the refetch
  // the mark's invalidation triggers, and the only way the page learns the
  // new state (no optimistic update). After it, the dot and the button go.
  it("Mark all as read sends the mark, and the refetched list clears the dots and the button", async () => {
    // Arrange
    serveNotifications([[fromBob()], [fromBob({ isRead: true })]]);
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(<NotificationPage />, loggedIn);
    const markAll = await screen.findByRole("button", {
      name: "Mark all as read",
    });
    recorder.clear();

    // Act
    await user.click(markAll);

    // Assert
    await waitFor(() => expect(screen.queryByLabelText("Unread")).toBeNull());
    expect(
      screen.queryByRole("button", { name: "Mark all as read" }),
    ).toBeNull();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls).toEqual([
      "PUT /notifications/mark-all-as-read",
      "GET /notifications",
    ]);
  });
});

describe("NotificationPage: opening a notification", () => {
  // Extended: a notification row has no role or name of its own (a div
  // with an onClick), so the test clicks the sender's name inside it, as a
  // user would. An unread one is marked read (by its own id) on the way to
  // the sender's profile.
  it("clicking an unread notification marks it read and opens the sender's profile", async () => {
    // Arrange
    serveNotifications([[fromBob()]]);
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(<NotificationPage />, loggedIn);
    const sender = await screen.findByText("bob002");

    // Act
    await user.click(sender);

    // Assert
    expect(await screen.findByText("at /users/bob002")).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls.filter((call) => !call.startsWith("GET"))).toEqual([
      "PUT /notifications/mark-as-read/7",
    ]);
  });

  // Marking a read notification again is a wasted request per click (and,
  // with B50, the one that went out on every click).
  it("clicking a read notification only opens the sender's profile", async () => {
    // Arrange
    serveNotifications([[fromBob({ isRead: true })]]);
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(<NotificationPage />, loggedIn);
    const sender = await screen.findByText("bob002");

    // Act
    await user.click(sender);

    // Assert
    expect(await screen.findByText("at /users/bob002")).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls.filter((call) => !call.startsWith("GET"))).toEqual(
      [],
    );
  });
});

describe("NotificationPage: the payload the backend sends today (B50)", () => {
  // Extended: every other test here uses the frontend's `isRead`, the
  // fixed contract. This one answers with what NotificationResponse.java
  // serialises today: a boolean field named isRead goes out as "read"
  // (Lombok's isRead() getter), with no isRead key. That doesn't fit
  // NotificationResponse, hence the cast through unknown. The test asserts
  // the correct behaviour, so it fails until B50 is fixed.
  //
  // This test and the backend's
  // NotificationControllerTest.notifications_serialiseReadFlagAsIsRead
  // move together: when B50 is fixed, whichever side changes, update this
  // payload to the fixed wire shape and un-skip both in the same commit.
  it.skip('B50: the API sends "read", the frontend reads isRead', async () => {
    // Arrange: a read notification as it arrives today
    const { isRead: _isRead, ...rest } = fromBob();
    const wireShape = { ...rest, read: true } as unknown;
    serveNotifications([[wireShape]]);
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(<NotificationPage />, loggedIn);
    const sender = await screen.findByText("bob002");

    // Assert: shown as read
    expect(screen.queryByLabelText("Unread")).toBeNull();
    expect(
      screen.queryByRole("button", { name: "Mark all as read" }),
    ).toBeNull();

    // Act: open it
    await user.click(sender);

    // Assert: no mark for a notification that's already read
    expect(await screen.findByText("at /users/bob002")).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls.filter((call) => !call.startsWith("GET"))).toEqual(
      [],
    );
  });
});
