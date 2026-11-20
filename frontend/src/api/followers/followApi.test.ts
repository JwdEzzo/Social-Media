import { afterEach, describe, expect, it, vi } from "vitest";
import { configureStore } from "@reduxjs/toolkit";
import { api } from "@/api/api";
import { followApi } from "@/api/followers/followApi";
import { postApi } from "@/api/posts/postApi";
import { searchApi } from "@/api/search/searchApi";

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
