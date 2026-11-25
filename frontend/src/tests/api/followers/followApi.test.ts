import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { configureStore } from "@reduxjs/toolkit";
import { api } from "@/api/api";
import { followApi } from "@/api/followers/followApi";
import { notificationApi } from "@/api/notifications/notificationApi";
import { postApi } from "@/api/posts/postApi";
import { searchApi } from "@/api/search/searchApi";
import { userApi } from "@/api/users/userApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { makeTestStore } from "@/tests/support/render";

// The real api slice over a stubbed fetch that answers every request with one
// empty page. `paths` records each request's path, so a test can see what refetched.
function setup() {
  const paths: string[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (request: Request) => {
      paths.push(new URL(request.url).pathname.replace("/api/instagram", ""));
      return Response.json({
        content: [],
        page: { size: 10, number: 0, totalElements: 0, totalPages: 0 },
      });
    }),
  );

  const store = configureStore({
    reducer: {
      [api.reducerPath]: api.reducer,
      // prepareHeaders reads auth.token
      auth: () => ({ token: null }),
    },
    middleware: (getDefault) => getDefault().concat(api.middleware),
  });

  return { paths, store };
}

describe("toggleFollow cache invalidation (B33)", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("refetches every post list, since the server filters each by follow state", async () => {
    const { paths, store } = setup();
    const e = postApi.endpoints;

    // Subscribe the way mounted components would, and wait for the first loads
    await Promise.all([
      store.dispatch(e.getPosts.initiate()),
      store.dispatch(e.getPostsExcludingCurrentUser.initiate()),
      store.dispatch(e.getFollowingPostsByUserId.initiate()),
      store.dispatch(e.getPostsLikedByCurrentUser.initiate()),
      store.dispatch(e.getPostsSavedByCurrentUser.initiate()),
      store.dispatch(e.getPostsByUsername.initiate("alice")),
      store.dispatch(
        e.getPrivateAccountPostsUserFollows.initiate({
          privateAccountUsername: "alice",
        }),
      ),
      store.dispatch(searchApi.endpoints.getPostsByDescription.initiate("cat")),
    ]);
    const lists = [...paths].sort();
    paths.length = 0;

    await store.dispatch(followApi.endpoints.toggleFollow.initiate("alice"));
    // Invalidation refetches are dispatched after the mutation settles
    await vi.waitFor(() => expect(paths.length).toBeGreaterThan(lists.length));

    expect(paths[0]).toBe("/follows/following/alice");
    expect(paths.slice(1).sort()).toEqual(lists);
  });

  it("refetches my outgoing requests and their count, since following a private account sends one (B37)", async () => {
    const { paths, store } = setup();
    const e = followApi.endpoints;

    await Promise.all([
      store.dispatch(e.getAllOutgoingFollowRequests.initiate()),
      store.dispatch(e.getOutgoingFollowRequestsCount.initiate()),
    ]);
    paths.length = 0;

    await store.dispatch(e.toggleFollow.initiate("alice"));
    await vi.waitFor(() => expect(paths.length).toBeGreaterThan(2));

    expect(paths.slice(1).sort()).toEqual([
      "/follow-requests/outgoing",
      "/follow-requests/outgoing/count",
    ]);
  });
});

// The tests below use msw (src/tests/support) instead of the fetch stub
// above. The stub is only installed inside the two tests that call setup(),
// and removed after each, so msw sees every request here.

const f = followApi.endpoints;

describe("followApi request shape", () => {
  beforeEach(() => {
    answerEveryRequest();
  });

  const paging = { page: "0", size: "10", sort: "createdAt,desc" };

  // FollowController and FollowRequestController's mappings. Accept,
  // decline and cancel send only the request id: the username args pick
  // cache tags and aren't sent.
  it.each([
    [
      "toggleFollow",
      f.toggleFollow.initiate("bob002"),
      "POST",
      "/follows/following/bob002",
      {},
    ],
    [
      "getFollowerCount",
      f.getFollowerCount.initiate("bob002"),
      "GET",
      "/follows/user/bob002/follower-count",
      {},
    ],
    [
      "getFollowingCount",
      f.getFollowingCount.initiate("bob002"),
      "GET",
      "/follows/user/bob002/following-count",
      {},
    ],
    [
      "isFollowed",
      f.isFollowed.initiate("bob002"),
      "GET",
      "/follows/already-follows/bob002",
      {},
    ],
    [
      "hasPendingRequest",
      f.hasPendingRequest.initiate("bob002"),
      "GET",
      "/follows/pending-request/bob002",
      {},
    ],
    [
      "getIncomingFollowRequests",
      f.getIncomingFollowRequests.initiate(),
      "GET",
      "/follow-requests/incoming",
      paging,
    ],
    [
      "getIncomingFollowRequestsCount",
      f.getIncomingFollowRequestsCount.initiate(),
      "GET",
      "/follow-requests/incoming/count",
      {},
    ],
    [
      "getAllOutgoingFollowRequests",
      f.getAllOutgoingFollowRequests.initiate(),
      "GET",
      "/follow-requests/outgoing",
      paging,
    ],
    [
      "getOutgoingFollowRequestsCount",
      f.getOutgoingFollowRequestsCount.initiate(),
      "GET",
      "/follow-requests/outgoing/count",
      {},
    ],
    [
      "acceptFollowRequest",
      f.acceptFollowRequest.initiate({
        requestId: 3,
        requesterUsername: "bob002",
      }),
      "PUT",
      "/follow-requests/accept/3",
      {},
    ],
    [
      "declineFollowRequest",
      f.declineFollowRequest.initiate({
        requestId: 3,
        requesterUsername: "bob002",
      }),
      "PUT",
      "/follow-requests/decline/3",
      {},
    ],
    [
      "cancelFollowRequest",
      f.cancelFollowRequest.initiate({
        requestId: 3,
        targetUsername: "bob002",
      }),
      "DELETE",
      "/follow-requests/cancel/3",
      {},
    ],
  ] as const)("%s", async (_name, action, method, path, query) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject({ method, path, query, body: undefined });
  });
});

describe("followApi cache invalidation", () => {
  beforeEach(() => {
    answerEveryRequest();
  });

  // Following bob updates bob's follow button (followed / pending), the
  // counts and the follow lists. carol's button on the same screen (a
  // suggestions list) must not refetch, nor my notification badge (the
  // follow notifies bob, not me). (Post lists and outgoing requests: the
  // stub-based tests above.)
  it("toggleFollow refetches that user's follow state, the counts and the follow lists", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      [
        f.isFollowed.initiate("bob002"),
        f.hasPendingRequest.initiate("bob002"),
        f.isFollowed.initiate("carol003"),
        f.hasPendingRequest.initiate("carol003"),
        f.getFollowerCount.initiate("bob002"),
        f.getFollowingCount.initiate("alice001"),
        userApi.endpoints.getFollowersByUserId.initiate(2),
        notificationApi.endpoints.getUnreadNotificationCount.initiate(),
      ],
      f.toggleFollow.initiate("bob002"),
    );

    expect(sent).toBe("POST /follows/following/bob002");
    expect(refetched).toEqual([
      "GET /follows/already-follows/bob002",
      "GET /follows/pending-request/bob002",
      "GET /follows/user/alice001/following-count",
      "GET /follows/user/bob002/follower-count",
      "GET /users/followers/2",
    ]);
  });

  // The queries alice's own profile has open while she handles bob's
  // request: her incoming requests and their count, her follower count and
  // list, and her notifications (the server removes the request
  // notification on accept and on decline).
  const ownProfile = () => [
    f.getIncomingFollowRequests.initiate(),
    f.getIncomingFollowRequestsCount.initiate(),
    f.getFollowerCount.initiate("alice001"),
    userApi.endpoints.getFollowersByUserId.initiate(1),
    notificationApi.endpoints.getLatest3Notifications.initiate(),
    f.isFollowed.initiate("bob002"),
  ];

  // Accepting makes bob a follower: the count and list grow. Whether alice
  // follows bob doesn't change, so that button stays.
  it("acceptFollowRequest refetches the requests, follower count and list, and notifications", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      ownProfile(),
      f.acceptFollowRequest.initiate({
        requestId: 3,
        requesterUsername: "bob002",
      }),
    );

    expect(sent).toBe("PUT /follow-requests/accept/3");
    expect(refetched).toEqual([
      "GET /follow-requests/incoming",
      "GET /follow-requests/incoming/count",
      "GET /follows/user/alice001/follower-count",
      "GET /notifications/latest-3",
      "GET /users/followers/1",
    ]);
  });

  // Declining adds no follower, so the count and list must not refetch.
  it("declineFollowRequest refetches the requests and notifications, not the followers", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      ownProfile(),
      f.declineFollowRequest.initiate({
        requestId: 3,
        requesterUsername: "bob002",
      }),
    );

    expect(sent).toBe("PUT /follow-requests/decline/3");
    expect(refetched).toEqual([
      "GET /follow-requests/incoming",
      "GET /follow-requests/incoming/count",
      "GET /notifications/latest-3",
    ]);
  });

  // alice cancels her request to bob: her outgoing list and count shrink,
  // and bob's button goes from Pending back to Follow. carol's Pending stays.
  it("cancelFollowRequest refetches my requests and that user's pending state", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      [
        f.getAllOutgoingFollowRequests.initiate(),
        f.getOutgoingFollowRequestsCount.initiate(),
        f.hasPendingRequest.initiate("bob002"),
        f.hasPendingRequest.initiate("carol003"),
        f.getFollowerCount.initiate("bob002"),
      ],
      f.cancelFollowRequest.initiate({
        requestId: 3,
        targetUsername: "bob002",
      }),
    );

    expect(sent).toBe("DELETE /follow-requests/cancel/3");
    expect(refetched).toEqual([
      "GET /follow-requests/outgoing",
      "GET /follow-requests/outgoing/count",
      "GET /follows/pending-request/bob002",
    ]);
  });
});
