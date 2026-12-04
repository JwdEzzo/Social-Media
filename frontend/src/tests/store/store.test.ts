import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { http, HttpResponse } from "msw";
import { aCurrentUser } from "@/tests/support/fixtures";
import { api, server } from "@/tests/support/server";
import { memoryStorage } from "@/tests/support/storage";

// Uses the real store singleton: store.ts's own wiring (root reducer reset,
// resetApisOnLogout) is under test. authSlice reads localStorage at import,
// so each test logs in alice001, then imports fresh modules.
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

  // The root reducer alone empties state.api, so only RTK's subscription
  // registry (inside the middleware) shows whether resetApiState ran. Read
  // via internal_getRTKQSubscriptions, as RTK's hooks do.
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
