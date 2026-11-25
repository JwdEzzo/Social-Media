import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { http, HttpResponse } from "msw";
import { aCurrentUser } from "@/tests/support/fixtures";
import { api, server } from "@/tests/support/server";
import { memoryStorage } from "@/tests/support/storage";

// These tests use the app's real store singleton, the one main.tsx
// provides, not makeTestStore: what's under test is store.ts's own wiring
// (the root reducer's reset and the resetApisOnLogout middleware), which the
// test store leaves out.
//
// authSlice reads localStorage when it's imported, and the store imports
// it, so each test installs a logged-in alice001 first and then imports
// fresh copies of the store and everything that dispatches into it (the
// same module generation; a statically imported userApi would be a
// different instance from the fresh store's).
async function loadApp() {
  vi.stubGlobal(
    "localStorage",
    memoryStorage({ token: "token", username: "alice001" }),
  );
  vi.resetModules();
  const [
    { store },
    { userApi },
    { api: sharedApi },
    auth,
    viewPost,
    reply,
    edit,
  ] = await Promise.all([
    import("@/store/store"),
    import("@/api/users/userApi"),
    import("@/api/api"),
    import("@/auth/authSlice"),
    import("@/slices/viewPostSlice"),
    import("@/slices/replyModeSlice"),
    import("@/slices/editModeSlice"),
  ]);
  return { store, userApi, sharedApi, auth, viewPost, reply, edit };
}

beforeEach(() => {
  server.use(
    http.get(api("/users/me"), () => HttpResponse.json(aCurrentUser())),
  );
});
afterEach(() => {
  vi.unstubAllGlobals();
});

describe("store logout reset", () => {
  // alice001 has a post open with a reply and an edit in progress. After
  // logout, the next person at this browser must start from a blank app,
  // not inside alice's modal or composer.
  it("logout returns every slice to its initial state", async () => {
    // Arrange
    const { store, auth, viewPost, reply, edit } = await loadApp();
    store.dispatch(viewPost.openPostModal(7));
    store.dispatch(viewPost.saveHomePageScrollPosition(1200));
    store.dispatch(reply.enterReplyMode({ commentId: 3, username: "bob002" }));
    store.dispatch(edit.enterEditCommentMode(4));

    // Act
    store.dispatch(auth.logout());

    // Assert
    const state = store.getState();
    expect(state.auth).toEqual({
      token: null,
      username: null,
      isAuthenticated: false,
    });
    expect(state.viewPostModal).toEqual({
      isOpen: false,
      selectedPostId: null,
      modalScrollPosition: 0,
      homePageScrollPosition: 0,
    });
    expect(state.replyModeSlice).toEqual({
      isReplying: false,
      commentId: null,
      username: null,
    });
    expect(state.editModeSlice).toEqual({
      isEditing: false,
      commentId: null,
      replyId: null,
      editType: null,
    });
  });

  // The "nothing from the previous user survives" guarantee. The root
  // reducer alone already empties state.api, so checking only the cache
  // would pass without resetApisOnLogout. What only the middleware's
  // resetApiState clears is RTK Query's subscription registry, which lives
  // inside the API middleware, not in state. RTK's hooks read it to decide
  // whether a cache entry is in use. There is no public selector for it, so
  // the test asks the middleware the same way the hooks do
  // (internal_getRTKQSubscriptions). A count left at 1 would keep a dead
  // entry for alice's /users/me alive in the registry after she's gone.
  it("logout drops the previous user's cached queries and their subscriptions", async () => {
    // Arrange: alice's own profile is loaded and still mounted
    const { store, userApi, sharedApi, auth } = await loadApp();
    const subscription = store.dispatch(
      userApi.endpoints.getCurrentUser.initiate("alice001"),
    );
    await subscription;
    const registry = store.dispatch(
      sharedApi.internalActions.internal_getRTKQSubscriptions(),
    ) as unknown as { getSubscriptionCount(cacheKey: string): number };
    expect(registry.getSubscriptionCount(subscription.queryCacheKey)).toBe(1);

    // Act
    store.dispatch(auth.logout());

    // Assert
    expect(store.getState().api.queries).toEqual({});
    expect(registry.getSubscriptionCount(subscription.queryCacheKey)).toBe(0);
  });
});
