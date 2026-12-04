import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { http, HttpResponse } from "msw";
import { followApi } from "@/api/followers/followApi";
import { notificationApi } from "@/api/notifications/notificationApi";
import { postLikesApi } from "@/api/posts/postLikesApi";
import { searchApi } from "@/api/search/searchApi";
import { userApi } from "@/api/users/userApi";
import { AccountStatus } from "@/types/enums";
import {
  answerEveryRequest,
  isSettled,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { aCurrentUser, aUser } from "@/tests/support/fixtures";
import { makeTestStore } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";
import { memoryStorage } from "@/tests/support/storage";

const e = userApi.endpoints;
const loggedIn = { auth: { username: "alice001" } };

beforeEach(() => {
  answerEveryRequest();
  // setCredentials and logout write to localStorage
  vi.stubGlobal("localStorage", memoryStorage());
});
afterEach(() => {
  vi.unstubAllGlobals();
});

// The user queries tag themselves from the response (id and username), so
// they need real users rather than answerEveryRequest's empty page.
function answerUsers() {
  server.use(
    http.get(api("/users/me"), () => HttpResponse.json(aCurrentUser())),
    http.get(api("/users/username/:username"), ({ params }) =>
      HttpResponse.json(
        aUser({
          id: params.username === "alice001" ? 1 : 2,
          username: String(params.username),
        }),
      ),
    ),
  );
}

describe("userApi request shape", () => {
  const paging = { page: "0", size: "10", sort: "id,asc" };

  // AppUserController's mappings. User lists page by id,asc: a stable order,
  // so a user doesn't appear on two pages when someone new signs up.
  it.each([
    [
      "getUsers",
      e.getUsers.initiate(),
      { method: "GET", path: "/users", query: paging },
    ],
    [
      "getCurrentUser",
      e.getCurrentUser.initiate("alice001"),
      { method: "GET", path: "/users/me", query: {} },
    ],
    [
      "getUserByUsername",
      e.getUserByUsername.initiate("bob002"),
      { method: "GET", path: "/users/username/bob002" },
    ],
    [
      "getUsersExcludingCurrentUser",
      e.getUsersExcludingCurrentUser.initiate(),
      { method: "GET", path: "/users/excluded", query: paging },
    ],
    [
      "getFollowersByUserId",
      e.getFollowersByUserId.initiate(2),
      { method: "GET", path: "/users/followers/2", query: paging },
    ],
    [
      "getFollowingsByUserId",
      e.getFollowingsByUserId.initiate(2),
      { method: "GET", path: "/users/followings/2", query: paging },
    ],
    [
      "getUsersWhoLikedPost",
      e.getUsersWhoLikedPost.initiate(5),
      { method: "GET", path: "/users/liked-post/5", query: paging },
    ],
    [
      "signUp",
      e.signUp.initiate({
        email: "a@example.com",
        username: "alice001",
        password: "Secret123",
      }),
      {
        method: "POST",
        path: "/users/sign-up",
        body: {
          email: "a@example.com",
          username: "alice001",
          password: "Secret123",
        },
      },
    ],
    [
      // currentUsername goes in the path, the rest is the body
      "updateUserCredentials",
      e.updateUserCredentials.initiate({
        currentUsername: "alice001",
        oldPassword: "Old12345",
        newPassword: "New12345",
      }),
      {
        method: "PUT",
        path: "/users/username/alice001/update-credentials",
        body: { oldPassword: "Old12345", newPassword: "New12345" },
      },
    ],
    [
      // the server reads whose account from the token; username is tags-only
      "toggleAccountStatus",
      e.toggleAccountStatus.initiate({ username: "alice001" }),
      {
        method: "PATCH",
        path: "/users/toggle-account-status",
        body: undefined,
      },
    ],
  ] as const)("%s", async (_name, action, expected) => {
    const request = await requestSentBy(makeTestStore(loggedIn), action);

    expect(request).toMatchObject(expected);
  });

  // The part names are the backend's @RequestParam("bioText") and
  // @RequestParam("profileImage"); a renamed part is silently ignored there
  // (both are optional), so the save "works" and changes nothing.
  it("updateUserProfileWithUpload sends the bio and picture as multipart parts", async () => {
    const request = await requestSentBy(
      makeTestStore(loggedIn),
      e.updateUserProfileWithUpload.initiate({
        username: "alice001",
        bioText: "Hello",
        profileImage: new File(["png"], "me.png", { type: "image/png" }),
      }),
    );

    expect(request).toMatchObject({
      method: "PUT",
      path: "/users/username/alice001/update-profile-upload",
    });
    const body = request.body as FormData;
    expect([...body.keys()]).toEqual(["bioText", "profileImage"]);
    expect(body.get("bioText")).toBe("Hello");
    expect(body.get("profileImage")).toBeInstanceOf(File);
  });

  // An omitted part means "keep it", "" means "clear the bio". Sending
  // "undefined" or dropping the empty string would change the wrong thing.
  it.each([
    ["keeps both (no parts)", {}, []],
    ["clears the bio (empty bioText part)", { bioText: "" }, [["bioText", ""]]],
  ] as const)("updateUserProfileWithUpload %s", async (_name, args, parts) => {
    const request = await requestSentBy(
      makeTestStore(loggedIn),
      e.updateUserProfileWithUpload.initiate({ username: "alice001", ...args }),
    );

    // No parts at all is a multipart body with no fields; fetch may send it
    // as an empty body, which the recorder reads as undefined.
    const body = request.body as FormData | undefined;
    expect(body ? [...body.entries()] : []).toEqual(parts);
  });
});

describe("userApi cache invalidation", () => {
  // A new account appears in the user lists (the all-users list and user
  // search share { UserList, ALL }); someone's profile doesn't change.
  it("signUp refetches the user lists", async () => {
    const { refetched } = await refetchesAfter(
      makeTestStore(),
      [
        e.getUsers.initiate(),
        searchApi.endpoints.searchUsersByUsername.initiate("ali"),
        e.getUsersExcludingCurrentUser.initiate(),
      ],
      e.signUp.initiate({
        email: "c@example.com",
        username: "carol003",
        password: "Secret123",
      }),
    );

    expect(refetched).toEqual(["GET /searches/search", "GET /users"]);
  });

  // The edited profile (and the same account's /users/me) and the user lists
  // that show the bio and picture; another user's profile stays.
  it("updateUserProfileWithUpload refetches my profile and the user lists", async () => {
    answerUsers();

    const { refetched } = await refetchesAfter(
      makeTestStore(loggedIn),
      [
        e.getCurrentUser.initiate("alice001"),
        e.getUserByUsername.initiate("alice001"),
        e.getUserByUsername.initiate("bob002"),
        e.getUsers.initiate(),
        e.getUsersExcludingCurrentUser.initiate(),
      ],
      e.updateUserProfileWithUpload.initiate({
        username: "alice001",
        bioText: "Hi",
      }),
    );

    expect(refetched).toEqual([
      "GET /users",
      "GET /users/excluded",
      "GET /users/me",
      "GET /users/username/alice001",
    ]);
  });

  // An email-only change keeps the token valid, so the profile refetches
  // with it.
  it("updateUserCredentials without a rename refetches my profile and the user lists", async () => {
    answerUsers();
    server.use(
      http.put(api("/users/username/alice001/update-credentials"), () =>
        HttpResponse.json({ token: "token", username: "alice001" }),
      ),
    );

    const { refetched } = await refetchesAfter(
      makeTestStore(loggedIn),
      [
        e.getCurrentUser.initiate("alice001"),
        e.getUserByUsername.initiate("bob002"),
        e.getUsers.initiate(),
      ],
      e.updateUserCredentials.initiate({
        currentUsername: "alice001",
        email: "new@example.com",
        oldPassword: "Old12345",
      }),
    );

    expect(refetched).toEqual(["GET /users", "GET /users/me"]);
  });

  // After a rename the old token names a username that no longer exists. The
  // new username starts fresh cache entries, so nothing under the old one
  // needs to refetch.
  it("updateUserCredentials with a rename refetches nothing", async () => {
    answerUsers();
    server.use(
      http.put(api("/users/username/alice001/update-credentials"), () =>
        HttpResponse.json({ token: "new-token", username: "alicia" }),
      ),
    );

    const { refetched } = await refetchesAfter(
      makeTestStore(loggedIn),
      [e.getCurrentUser.initiate("alice001"), e.getUsers.initiate()],
      e.updateUserCredentials.initiate({
        currentUsername: "alice001",
        username: "alicia",
        oldPassword: "Old12345",
      }),
    );

    expect(refetched).toEqual([]);
  });

  // B54. A password change bumps tokenVersion, so the old token dies just
  // like after a rename, but the username stays the same and /users/me
  // refetches. It used to refetch at once, with the old token, through
  // invalidatesTags; EditCredentials swapped in the new token right after
  // unwrap() resolved, before that 401 came back, so baseQueryWithReauth saw
  // a token in the store and logged the user out. The mutation now stores
  // the new session itself and only then invalidates.
  //
  // The /users/me handler stands for the server: it accepts the old token
  // until the password changes, and only the new one after.
  it("B54: a password-only change keeps the user logged in", async () => {
    // Arrange
    let passwordChanged = false;
    server.use(
      http.get(api("/users/me"), ({ request }) => {
        const token = request.headers.get("authorization");
        const valid = passwordChanged ? "Bearer new-token" : "Bearer token";
        return token === valid
          ? HttpResponse.json(aCurrentUser())
          : HttpResponse.json({ message: "Token expired" }, { status: 401 });
      }),
      http.put(api("/users/username/alice001/update-credentials"), () => {
        passwordChanged = true;
        return HttpResponse.json({ token: "new-token", username: "alice001" });
      }),
    );
    const store = makeTestStore(loggedIn);
    await store.dispatch(e.getCurrentUser.initiate("alice001"));

    const recorder = recordRequests();

    // Act: what EditCredentials' submit does
    await store
      .dispatch(
        e.updateUserCredentials.initiate({
          currentUsername: "alice001",
          oldPassword: "Old12345",
          newPassword: "New12345",
        }),
      )
      .unwrap();
    await vi.waitFor(() => expect(isSettled(store)).toBe(true));

    // Assert: still logged in, and the profile refetched with the new token
    expect(store.getState().auth.token).toBe("new-token");
    expect(
      recorder.requests
        .filter((r) => r.path === "/users/me")
        .map((r) => r.authorization),
    ).toEqual(["Bearer new-token"]);
  });

  // The profile's account-status label comes from getUserByUsername.
  it("toggleAccountStatus refetches my profile", async () => {
    answerUsers();
    server.use(
      http.patch(api("/users/toggle-account-status"), () =>
        HttpResponse.json(AccountStatus.PUBLIC),
      ),
    );

    const { refetched } = await refetchesAfter(
      makeTestStore(loggedIn),
      [
        e.getUserByUsername.initiate("alice001"),
        e.getUserByUsername.initiate("bob002"),
      ],
      e.toggleAccountStatus.initiate({ username: "alice001" }),
    );

    expect(refetched).toEqual(["GET /users/username/alice001"]);
  });

  // B55. Going public makes the server accept every pending request
  // (AppUserService.toggleAccountStatus -> followService.acceptAllPendingRequests),
  // exactly what acceptFollowRequest does one at a time. But the toggle
  // doesn't invalidate what accepting changes, so alice's own profile keeps
  // the old follower count, followers list, request count and the "sent you
  // a follow request" notifications until a reload.
  it.skip("B55: going public refetches the follower count, followers, requests and notifications", async () => {
    answerUsers();
    server.use(
      http.patch(api("/users/toggle-account-status"), () =>
        HttpResponse.json(AccountStatus.PUBLIC),
      ),
    );

    const { refetched } = await refetchesAfter(
      makeTestStore(loggedIn),
      [
        followApi.endpoints.getFollowerCount.initiate("alice001"),
        followApi.endpoints.getIncomingFollowRequestsCount.initiate(),
        e.getFollowersByUserId.initiate(1),
        notificationApi.endpoints.getLatest3Notifications.initiate(),
      ],
      e.toggleAccountStatus.initiate({ username: "alice001" }),
    );

    expect(refetched).toEqual([
      "GET /follow-requests/incoming/count",
      "GET /follows/user/alice001/follower-count",
      "GET /notifications/latest-3",
      "GET /users/followers/1",
    ]);
  });

  // The "liked by" list is tagged with the post's PostLike tag, so a like
  // or unlike on that post refreshes it, and only that post's list.
  it("getUsersWhoLikedPost refetches when that post is liked", async () => {
    const { refetched } = await refetchesAfter(
      makeTestStore(loggedIn),
      [e.getUsersWhoLikedPost.initiate(5), e.getUsersWhoLikedPost.initiate(6)],
      postLikesApi.endpoints.togglePostLike.initiate(5),
    );

    expect(refetched).toEqual(["GET /users/liked-post/5"]);
  });
});
