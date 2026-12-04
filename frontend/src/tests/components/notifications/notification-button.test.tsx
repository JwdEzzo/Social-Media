// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import NotificationButton from "@/components/notifications/notification-button";
import { isSettled } from "@/tests/support/cache";
import { renderWithProviders } from "@/tests/support/render";
import { api, server } from "@/tests/support/server";

// The bell's badge: the server's unread count, which is independent of the
// per-notification read flag (so B50 never showed here).

function serveUnreadCount(count: number) {
  server.use(
    http.get(api("/notifications/unread-count"), () =>
      HttpResponse.json(count),
    ),
  );
}

const loggedIn = { auth: { username: "alice001" } };

describe("NotificationButton", () => {
  // Extended: the bell has no accessible name of its own (its icon is
  // aria-hidden), so the badge's number is the button's whole text; the
  // test reads it from there. Above 99 the badge is capped so it fits the
  // circle.
  it.each([
    [3, "3"],
    [150, "99+"],
  ])("shows an unread count of %i as %s", async (count, badge) => {
    // Arrange
    serveUnreadCount(count);

    // Act
    renderWithProviders(<NotificationButton />, loggedIn);

    // Assert
    expect(await screen.findByText(badge)).toBeInTheDocument();
    expect(screen.getByRole("button")).toHaveTextContent(badge);
  });

  // No unread notifications: no badge at all, not a "0" bubble.
  it("shows no badge when nothing is unread", async () => {
    // Arrange
    serveUnreadCount(0);

    // Act
    const { store } = renderWithProviders(<NotificationButton />, loggedIn);

    // Assert
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(screen.getByRole("button")).toHaveTextContent(/^$/);
  });
});
