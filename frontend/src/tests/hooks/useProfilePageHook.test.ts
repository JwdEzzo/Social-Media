// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { act, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { useProfileLogic } from "@/hooks/useProfilePageHook";
import { AccountStatus } from "@/types/enums";
import { isSettled } from "@/tests/support/cache";
import {
  aCurrentUser,
  aPage,
  aPost,
  aUser,
} from "@/tests/support/fixtures";
import {
  renderHookWithProviders,
  type ProvidersOptions,
  type TestStore,
} from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// Each row is a privacy rule: a private account's posts only for a follower,
// via /posts/private-account/<name>; otherwise 403. Asserts on the whole
// sorted request log, so an extra request shows.

interface Profile {
  accountStatus: AccountStatus;
  // What /follows/already-follows/<name> answers for alice001
  followed?: boolean;
}

// A backend that knows `profiles` and 404s every other username. Every list
// endpoint answers one post, so "posts loaded" is visible in the state.
function serveProfiles(profiles: Record<string, Profile>) {
  const onePost = (username: string) =>
    HttpResponse.json(aPage([aPost({ username })]));
  server.use(
    http.get(api("/users/me"), () =>
      HttpResponse.json(aCurrentUser({ username: "alice001" })),
    ),
    http.get(api("/users/username/:username"), ({ params }) => {
      const username = params.username as string;
      const profile = profiles[username];
      return profile
        ? HttpResponse.json(
            aUser({ username, accountStatus: profile.accountStatus }),
          )
        : HttpResponse.json({ message: "User not found." }, { status: 404 });
    }),
    http.get(api("/follows/already-follows/:username"), ({ params }) =>
      HttpResponse.json(profiles[params.username as string]?.followed ?? false),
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
  );
}

const alice = { username: "alice001" };
const ownProfile = { route: "/me", path: "/me", auth: alice };
// alice001 viewing /users/<username>; `{ loggedOut: true }` for a visitor
const profileOf = (
  username: string,
  { loggedOut = false } = {},
): ProvidersOptions => ({
  route: `/users/${username}`,
  path: "/users/:username",
  auth: loggedOut ? undefined : alice,
});

// Extended: the queries chain (user, follow status, posts), each starting in
// an effect, so "nothing pending" can be briefly true. Wait for the end
// state, flush effects with an empty act, then settle.
async function untilQuiet(store: TestStore) {
  await act(async () => {});
  await waitFor(() => expect(isSettled(store)).toBe(true));
}

function sortedCalls(recorder: ReturnType<typeof recordRequests>) {
  return [...recorder.calls].sort();
}

describe("useProfileLogic: which posts query runs for which viewer", () => {
  // Your own account, private: the privacy rule doesn't apply to yourself,
  // so the standard endpoint, plus your Liked and Saved tabs, and no follow
  // status (you can't follow yourself).
  it("own private profile: standard posts, liked and saved, no follow status", async () => {
    // Arrange
    serveProfiles({ alice001: { accountStatus: AccountStatus.PRIVATE } });
    const recorder = recordRequests();

    // Act
    const { result, store } = renderHookWithProviders(
      () => useProfileLogic(true),
      ownProfile,
    );
    await waitFor(() => expect(result.current.state.sortedPosts).toHaveLength(1));
    await untilQuiet(store);

    // Assert
    expect(sortedCalls(recorder)).toEqual([
      "GET /follows/user/alice001/follower-count",
      "GET /follows/user/alice001/following-count",
      "GET /posts/liked-by-me",
      "GET /posts/saved-by-me",
      "GET /posts/user/alice001",
      "GET /posts/user/alice001/count",
      "GET /users/me",
      "GET /users/username/alice001",
    ]);
    expect(result.current.state.isOtherPrivateProfile).toBe(false);
  });

  // Someone else's public account: the standard endpoint, and nothing of
  // yours (Liked/Saved are your lists; under bob's name they'd be wrong).
  it("another public profile: standard posts, no follow status, no liked or saved", async () => {
    serveProfiles({ bob002: { accountStatus: AccountStatus.PUBLIC } });
    const recorder = recordRequests();

    const { result, store } = renderHookWithProviders(
      () => useProfileLogic(false),
      profileOf("bob002"),
    );
    await waitFor(() => expect(result.current.state.sortedPosts).toHaveLength(1));
    await untilQuiet(store);

    expect(sortedCalls(recorder)).toEqual([
      "GET /follows/user/bob002/follower-count",
      "GET /follows/user/bob002/following-count",
      "GET /posts/user/bob002",
      "GET /posts/user/bob002/count",
      "GET /users/me",
      "GET /users/username/bob002",
    ]);
  });

  // Extended: alice doesn't follow private bob. She may see his counts but
  // not his posts, so no posts request at all, on either endpoint: the
  // follower-only one would 403, and the standard one would leak them.
  it("another private profile, not followed: follow status, and no posts request", async () => {
    // Arrange
    serveProfiles({
      bob002: { accountStatus: AccountStatus.PRIVATE, followed: false },
    });
    const recorder = recordRequests();

    // Act
    const { result, store } = renderHookWithProviders(
      () => useProfileLogic(false),
      profileOf("bob002"),
    );
    await waitFor(() => expect(result.current.state.isFollowed).toBe(false));
    await untilQuiet(store);

    // Assert
    expect(sortedCalls(recorder)).toEqual([
      "GET /follows/already-follows/bob002",
      "GET /follows/user/bob002/follower-count",
      "GET /follows/user/bob002/following-count",
      "GET /posts/user/bob002/count",
      "GET /users/me",
      "GET /users/username/bob002",
    ]);
    expect(result.current.state).toMatchObject({
      isOtherPrivateProfile: true,
      isPostsLoading: false,
      isPostsError: false,
      sortedPosts: [],
    });
  });

  // Extended: alice follows private bob, so she sees his posts, through the
  // follower-only endpoint (the server checks the follow there). The
  // standard endpoint must not be called as well.
  it("another private profile, followed: the follower-only endpoint, not the standard one", async () => {
    serveProfiles({
      bob002: { accountStatus: AccountStatus.PRIVATE, followed: true },
    });
    const recorder = recordRequests();

    const { result, store } = renderHookWithProviders(
      () => useProfileLogic(false),
      profileOf("bob002"),
    );
    await waitFor(() => expect(result.current.state.sortedPosts).toHaveLength(1));
    await untilQuiet(store);

    expect(sortedCalls(recorder)).toEqual([
      "GET /follows/already-follows/bob002",
      "GET /follows/user/bob002/follower-count",
      "GET /follows/user/bob002/following-count",
      "GET /posts/private-account/bob002",
      "GET /posts/user/bob002/count",
      "GET /users/me",
      "GET /users/username/bob002",
    ]);
    expect(result.current.state.isFollowed).toBe(true);
  });

  // Extended: a logged-out visitor on private bob (/users/:username is
  // public). Nobody to follow with, so no follow-status request (it would
  // 401), no posts request, and no /users/me.
  it("a private profile viewed logged out: no follow status, no posts", async () => {
    // Arrange
    serveProfiles({ bob002: { accountStatus: AccountStatus.PRIVATE } });
    const recorder = recordRequests();

    // Act
    const { result, store } = renderHookWithProviders(
      () => useProfileLogic(false),
      profileOf("bob002", { loggedOut: true }),
    );
    await waitFor(() =>
      expect(result.current.state.profileUser?.username).toBe("bob002"),
    );
    await untilQuiet(store);

    // Assert
    expect(sortedCalls(recorder)).toEqual([
      "GET /follows/user/bob002/follower-count",
      "GET /follows/user/bob002/following-count",
      "GET /posts/user/bob002/count",
      "GET /users/username/bob002",
    ]);
    expect(result.current.state).toMatchObject({
      isOtherPrivateProfile: true,
      isFollowed: undefined,
      isFollowStatusLoading: false,
      isPostsLoading: false,
    });
  });

  // A mistyped /users/<name>: the page shows "user not found", not a
  // generic error or an endless spinner. Without a profile there's no
  // account status, so neither posts endpoint may run either.
  it("an unknown username: isUserNotFound, and no posts request", async () => {
    serveProfiles({});
    const recorder = recordRequests();

    const { result, store } = renderHookWithProviders(
      () => useProfileLogic(false),
      profileOf("nobody404"),
    );
    await waitFor(() => expect(result.current.state.isUserNotFound).toBe(true));
    await untilQuiet(store);

    expect(sortedCalls(recorder)).toEqual([
      "GET /follows/user/nobody404/follower-count",
      "GET /follows/user/nobody404/following-count",
      "GET /posts/user/nobody404/count",
      "GET /users/me",
      "GET /users/username/nobody404",
    ]);
    expect(result.current.state).toMatchObject({
      isUserLoading: false,
      isPostsLoading: false,
    });
  });

  // Extended: alice is on bob's private profile (followed), then opens
  // carol's (not followed). RTK's `data` still says true from bob while
  // carol's loads; a hook reading it would request her posts and get a 403.
  it("switching from a followed private profile to another private one doesn't request the new one's posts", async () => {
    // Arrange: bob's posts are on screen
    serveProfiles({
      bob002: { accountStatus: AccountStatus.PRIVATE, followed: true },
      carol003: { accountStatus: AccountStatus.PRIVATE, followed: false },
    });
    const recorder = recordRequests();
    const { result, store } = renderHookWithProviders(
      () => useProfileLogic(false),
      profileOf("bob002"),
    );
    await waitFor(() => expect(result.current.state.sortedPosts).toHaveLength(1));
    await untilQuiet(store);
    recorder.clear();

    // Act
    act(() => {
      void result.current.actions.navigate("/users/carol003");
    });
    await waitFor(() => expect(result.current.state.isFollowed).toBe(false));
    await untilQuiet(store);

    // Assert
    expect(sortedCalls(recorder)).toEqual([
      "GET /follows/already-follows/carol003",
      "GET /follows/user/carol003/follower-count",
      "GET /follows/user/carol003/following-count",
      "GET /posts/user/carol003/count",
      "GET /users/username/carol003",
    ]);
    expect(result.current.state.sortedPosts).toEqual([]);
  });
});
