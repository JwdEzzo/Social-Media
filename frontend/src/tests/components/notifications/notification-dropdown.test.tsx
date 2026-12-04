// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, within } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import NotificationDropdown from "@/components/notifications/notification-dropdown";
import { aCurrentUser, aNotification, aUser } from "@/tests/support/fixtures";
import { renderWithProviders } from "@/tests/support/render";
import { api, server } from "@/tests/support/server";

// The bell's menu: the latest three notifications, with the same unread
// dot as the notifications page.

describe("NotificationDropdown", () => {
  // Extended: the bell has no accessible name, so it's found as the only
  // button; rows are Radix menu items, found by sender. Only bob's is
  // unread: a dot must show on his row and not on carol's.
  it("marks the unread notification in the menu and not the read one", async () => {
    // Arrange
    server.use(
      // useOpenNotification asks who the viewer is (yourself opens /me)
      http.get(api("/users/me"), () =>
        HttpResponse.json(aCurrentUser({ username: "alice001" })),
      ),
      http.get(api("/notifications/unread-count"), () => HttpResponse.json(1)),
      http.get(api("/notifications/latest-3"), () =>
        HttpResponse.json([
          aNotification({
            id: 7,
            sender: aUser({ id: 2, username: "bob002" }),
            isRead: false,
          }),
          aNotification({
            id: 8,
            sender: aUser({ id: 3, username: "carol003" }),
            isRead: true,
          }),
        ]),
      ),
    );
    const { user } = renderWithProviders(<NotificationDropdown />, {
      auth: { username: "alice001" },
    });

    // Act
    await user.click(screen.getByRole("button"));

    // Assert
    const bobRow = await screen.findByRole("menuitem", { name: /^bob002/ });
    const carolRow = screen.getByRole("menuitem", { name: /^carol003/ });
    expect(within(bobRow).getByLabelText("Unread")).toBeInTheDocument();
    expect(within(carolRow).queryByLabelText("Unread")).toBeNull();
  });
});
