// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import ProfileView from "@/components/profile/ProfileView";
import { AccountStatus } from "@/types/enums";
import { isSettled } from "@/tests/support/cache";
import { aCurrentUser, aPage, aPost, aUser } from "@/tests/support/fixtures";
import {
  renderWithProviders,
  type ProvidersOptions,
} from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// What the profile page draws for each privacy row. Which posts query runs
// for which viewer is useProfileLogic's job (useProfilePageHook.test.ts pins
// the whole request log per row); these tests check what the page shows for
// it, and that no posts request goes out where the notice is shown.
//
// These tests live here rather than in UserProfilePage.test.tsx: that file
// mocks ProfileView (and Navigate) at module level to server-render the
// route's choice, and vi.mock applies to the whole file.

interface Profile {
  // What /users/username/<name> answers on each call; the last one repeats
  accountStatus: AccountStatus[];
  // What /follows/already-follows/<name> answers for alice001
  followed?: boolean;
}

// A backend that knows `profiles`. Every posts list answers one post titled
// "<username>'s post", so a loaded grid shows an image with that name.
function serveProfiles(profiles: Record<string, Profile>) {
  const calls: Record<string, number> = {};
  const onePost = (username: string) =>
    HttpResponse.json(
      aPage([aPost({ id: 5, username, description: `${username}'s post` })]),
    );
  server.use(
    http.get(api("/users/me"), () =>
      HttpResponse.json(aCurrentUser({ username: "alice001" })),
    ),
    http.get(api("/users/username/:username"), ({ params }) => {
      const username = params.username as string;
      const answers = profiles[username].accountStatus;
      const call = (calls[username] = (calls[username] ?? -1) + 1);
      return HttpResponse.json(
        aUser({
          username,
          accountStatus: answers[Math.min(call, answers.length - 1)],
        }),
      );
    }),
    http.patch(api("/users/toggle-account-status"), () =>
      HttpResponse.json(null),
    ),
    http.get(api("/follows/already-follows/:username"), ({ params }) =>
      HttpResponse.json(profiles[params.username as string].followed ?? false),
    ),
    http.get(api("/follows/pending-request/:username"), () =>
      HttpResponse.json(0),
    ),
    http.get(api("/follows/user/:username/follower-count"), () =>
      HttpResponse.json(3),
    ),
    http.get(api("/follows/user/:username/following-count"), () =>
      HttpResponse.json(4),
    ),
    http.get(api("/posts/user/:username/count"), () => HttpResponse.json(1)),
    http.get(api("/posts/user/:username"), ({ params }) =>
      onePost(params.username as string),
    ),
    http.get(api("/posts/private-account/:username"), ({ params }) =>
      onePost(params.username as string),
    ),
    http.get(api("/posts/liked-by-me"), () => HttpResponse.json(aPage([]))),
    http.get(api("/posts/saved-by-me"), () => HttpResponse.json(aPage([]))),
    // The grid tiles' hover counts
    http.get(api("/post-likes/post/:id/like-count"), () =>
      HttpResponse.json(0),
    ),
    http.get(api("/comments/post/:id/comment-count"), () =>
      HttpResponse.json(0),
    ),
  );
}

const alice = { username: "alice001" };
// alice001 (or a logged-out visitor) on /users/<username>
const profileOf = (
  username: string,
  { loggedOut = false } = {},
): ProvidersOptions => ({
  route: `/users/${username}`,
  path: "/users/:username",
  auth: loggedOut ? undefined : alice,
});

// Requests for a posts list (the standard or the follower-only endpoint),
// not the post count, which every profile requests
function postsListCalls(calls: string[]) {
  return calls.filter((call) =>
    /^GET \/posts\/(user|private-account)\/[^/]+$/.test(call),
  );
}

describe("ProfileView: another user's private account", () => {
  // Extended: alice doesn't follow bob, who is private. She must see the
  // notice in place of the grid, and the page must not ask for bob's posts
  // at all: the server answers either posts endpoint with a 403 for her,
  // which would turn the notice into "Could not load profile".
  it("shows the private notice and requests no posts when you don't follow them", async () => {
    // Arrange
    serveProfiles({
      bob002: { accountStatus: [AccountStatus.PRIVATE], followed: false },
    });
    const recorder = recordRequests();

    // Act
    const { store } = renderWithProviders(
      <ProfileView isOwnProfile={false} />,
      profileOf("bob002"),
    );

    // Assert
    expect(
      await screen.findByRole("heading", { name: "This account is private" }),
    ).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(postsListCalls(recorder.calls)).toEqual([]);
    expect(screen.queryByRole("img", { name: /bob002's post/ })).toBeNull();
  });

  // A follower is the one viewer who may see a private account's posts:
  // the grid, loaded through the follower-only endpoint.
  it("shows the grid from the follower-only endpoint when you follow them", async () => {
    // Arrange
    serveProfiles({
      bob002: { accountStatus: [AccountStatus.PRIVATE], followed: true },
    });
    const recorder = recordRequests();

    // Act
    renderWithProviders(
      <ProfileView isOwnProfile={false} />,
      profileOf("bob002"),
    );

    // Assert
    expect(
      await screen.findByRole("img", { name: "Post bob002's post" }),
    ).toBeInTheDocument();
    expect(screen.queryByText("This account is private")).toBeNull();
    expect(postsListCalls(recorder.calls)).toEqual([
      "GET /posts/private-account/bob002",
    ]);
  });

  // Extended: a logged-out visitor can open /users/<name> (the route is
  // public), but has no follow status to check (nobody is asking), so the
  // page can't wait for one: it must go straight to the notice. A page
  // that waited would show the loading tiles forever.
  it("shows the private notice to a logged-out visitor, without requesting posts", async () => {
    // Arrange
    serveProfiles({ bob002: { accountStatus: [AccountStatus.PRIVATE] } });
    const recorder = recordRequests();

    // Act
    const { store } = renderWithProviders(
      <ProfileView isOwnProfile={false} />,
      profileOf("bob002", { loggedOut: true }),
    );

    // Assert
    expect(
      await screen.findByRole("heading", { name: "This account is private" }),
    ).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(postsListCalls(recorder.calls)).toEqual([]);
  });
});

describe("ProfileView: your own account status toggle", () => {
  // Extended: the Settings item's label names the status you'd switch *to*.
  // The profile handler answers PRIVATE first and PUBLIC on its second call:
  // the second call is the refetch the toggle's invalidation triggers, and
  // the only way the page learns the new status (no optimistic update).
  it("offers 'Set Account to Public' on a private account, sends the toggle, and shows the new status", async () => {
    // Arrange
    serveProfiles({
      alice001: {
        accountStatus: [AccountStatus.PRIVATE, AccountStatus.PUBLIC],
      },
    });
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(<ProfileView isOwnProfile />, {
      route: "/me",
      path: "/me",
      auth: alice,
    });

    // step: open Settings, the item names the opposite status
    await user.click(await screen.findByRole("button", { name: "Settings" }));
    const toggle = await screen.findByRole("menuitem", {
      name: "Set Account to Public",
    });
    await waitFor(() => expect(isSettled(store)).toBe(true));
    recorder.clear();

    // step: click it, one PATCH goes out
    await user.click(toggle);
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls.filter((call) => !call.startsWith("GET"))).toEqual([
      "PATCH /users/toggle-account-status",
    ]);

    // step: reopen Settings, the refetched profile is public now
    await user.click(screen.getByRole("button", { name: "Settings" }));
    expect(
      await screen.findByRole("menuitem", { name: "Set Account to Private" }),
    ).toBeInTheDocument();
  });
});
