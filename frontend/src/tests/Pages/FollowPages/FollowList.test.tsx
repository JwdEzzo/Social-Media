// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import FollowList from "@/Pages/FollowPages/FollowList";
import { AccountStatus } from "@/types/enums";
import { isSettled } from "@/tests/support/cache";
import { aCurrentUser, aUser } from "@/tests/support/fixtures";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// A private account's followers and following are for the owner and their
// followers only, like its posts: the server answers the list with a 403
// for anyone else.

describe("FollowList on a private account you don't follow", () => {
  // Extended: alice doesn't follow bob, who is private. The page must
  // show the private notice and never ask for the list (user id 2's
  // followers or followings): that request is a 403, and the page would
  // show "Could not load profile" instead of the notice.
  it.each([
    ["followers", "Follow bob002 to see their followers."],
    ["following", "Follow bob002 to see their following."],
  ] as const)(
    "shows the private notice on the %s list and requests no list",
    async (listType, message) => {
      // Arrange
      server.use(
        http.get(api("/users/me"), () =>
          HttpResponse.json(aCurrentUser({ username: "alice001" })),
        ),
        http.get(api("/users/username/bob002"), () =>
          HttpResponse.json(
            aUser({
              id: 2,
              username: "bob002",
              accountStatus: AccountStatus.PRIVATE,
            }),
          ),
        ),
        http.get(api("/follows/already-follows/bob002"), () =>
          HttpResponse.json(false),
        ),
        http.get(api("/follows/user/bob002/follower-count"), () =>
          HttpResponse.json(3),
        ),
        http.get(api("/follows/user/bob002/following-count"), () =>
          HttpResponse.json(4),
        ),
      );
      const recorder = recordRequests();

      // Act
      const { store } = renderWithProviders(
        <FollowList profileUsername="bob002" listType={listType} />,
        { auth: { username: "alice001" } },
      );

      // Assert
      expect(
        await screen.findByRole("heading", {
          name: "This account is private",
        }),
      ).toBeInTheDocument();
      expect(screen.getByText(message)).toBeInTheDocument();
      await waitFor(() => expect(isSettled(store)).toBe(true));
      expect(
        recorder.calls.filter((call) => call.startsWith("GET /users/follow")),
      ).toEqual([]);
    },
  );
});
