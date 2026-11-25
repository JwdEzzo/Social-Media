import { afterEach, describe, expect, it, vi } from "vitest";
import { memoryStorage } from "@/tests/support/storage";

// The slice computes its initial state from localStorage once, when the
// module is first imported. So each test installs its storage first, then
// imports a fresh copy of the module (resetModules + dynamic import): a
// static import would run before any stub and read no storage at all, and a
// cached one would keep the first test's state.
async function loadAuthSlice(storage: Pick<Storage, "getItem">) {
  vi.stubGlobal("localStorage", storage);
  vi.resetModules();
  return import("@/auth/authSlice");
}

const loggedOut = { token: null, username: null, isAuthenticated: false };

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("authSlice initial state", () => {
  // A reload with both keys saved keeps the user logged in.
  it("is logged in when both the token and the username are stored", async () => {
    const { default: reducer } = await loadAuthSlice(
      memoryStorage({ token: "token", username: "alice001" }),
    );

    expect(reducer(undefined, { type: "init" })).toEqual({
      token: "token",
      username: "alice001",
      isAuthenticated: true,
    });
  });

  // Half a session is no session: with a token and no username the app
  // can't tell which profile is yours, and a username with no token would
  // look logged in until the first request came back 401.
  it.each([
    ["only the token", { token: "token" }],
    ["only the username", { username: "alice001" }],
    ["nothing", {}],
  ])("is logged out when storage holds %s", async (_name, stored) => {
    const { default: reducer } = await loadAuthSlice(memoryStorage(stored));

    expect(reducer(undefined, { type: "init" })).toEqual(loggedOut);
  });

  // Safari in private mode and some locked-down browsers throw on any
  // localStorage access. The app must still start, logged out, instead of
  // failing at import with a blank page.
  it("is logged out, not a crash, when reading storage throws", async () => {
    // Arrange: the error is logged; keep it out of the test output
    const logged = vi.spyOn(console, "error").mockImplementation(() => {});
    const throwing = {
      getItem: () => {
        throw new Error("SecurityError");
      },
    };

    // Act
    const { default: reducer } = await loadAuthSlice(throwing);

    // Assert
    expect(reducer(undefined, { type: "init" })).toEqual(loggedOut);
    expect(logged).toHaveBeenCalledOnce();
  });
});

describe("authSlice reducers", () => {
  // Both keys are written: the initial-state tests above show a reload
  // needs both, so persisting one would log the user out on the next reload.
  it("setCredentials logs in and persists the token and username", async () => {
    const storage = memoryStorage();
    const { default: reducer, setCredentials } = await loadAuthSlice(storage);

    const state = reducer(
      undefined,
      setCredentials({ token: "token", username: "alice001" }),
    );

    expect(state).toEqual({
      token: "token",
      username: "alice001",
      isAuthenticated: true,
    });
    expect(storage.getItem("token")).toBe("token");
    expect(storage.getItem("username")).toBe("alice001");
  });

  // A logout that left either key behind would log the user back in on
  // the next reload.
  it("logout clears the state and both stored keys", async () => {
    const storage = memoryStorage({ token: "token", username: "alice001" });
    const { default: reducer, logout } = await loadAuthSlice(storage);

    const state = reducer(undefined, logout());

    expect(state).toEqual(loggedOut);
    expect(storage.getItem("token")).toBeNull();
    expect(storage.getItem("username")).toBeNull();
  });
});
