import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { http, HttpResponse } from "msw";
import { userApi } from "@/api/users/userApi";
import { aCurrentUser } from "@/tests/support/fixtures";
import { makeTestStore, type TestStore } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";
import { memoryStorage } from "@/tests/support/storage";

// baseQueryWithReauth, through a real endpoint (GET /users/me). What it
// decides: the bearer header, the shape every error is normalised to
// (toApiError), and which 401s log the user out.

let storage: ReturnType<typeof memoryStorage>;
beforeEach(() => {
  storage = memoryStorage({ token: "token", username: "alice001" });
  vi.stubGlobal("localStorage", storage);
});
afterEach(() => {
  vi.unstubAllGlobals();
});

const loggedIn = { auth: { username: "alice001" } };

function getMe(store: TestStore) {
  return store.dispatch(userApi.endpoints.getCurrentUser.initiate("alice001"));
}

function answerMe(response: () => Response) {
  server.use(http.get(api("/users/me"), response));
}

describe("authorization header", () => {
  // Without it, every logged-in request is anonymous and the server answers
  // 401 or the public view of everything.
  it("sends the token as a bearer header when logged in", async () => {
    answerMe(() => HttpResponse.json(aCurrentUser()));
    const recorder = recordRequests();

    await getMe(makeTestStore(loggedIn));

    expect(recorder.requests.map((r) => r.authorization)).toEqual([
      "Bearer token",
    ]);
  });

  // A logged-out visitor must not send "Bearer null" or "Bearer undefined",
  // which the server would reject as a malformed token instead of treating
  // the request as anonymous.
  it("sends no authorization header when logged out", async () => {
    answerMe(() => HttpResponse.json(aCurrentUser()));
    const recorder = recordRequests();

    await getMe(makeTestStore());

    expect(recorder.requests.map((r) => r.authorization)).toEqual([null]);
  });
});

describe("toApiError", () => {
  // The server never answered (down, CORS, offline). There's no body to read,
  // so the message is the only thing the UI can show.
  it("maps a network error to the cannot-connect message", async () => {
    answerMe(() => HttpResponse.error());

    const { error } = await getMe(makeTestStore(loggedIn));

    expect(error).toEqual({
      status: "FETCH_ERROR",
      message: "Cannot connect to server. Please try again later.",
      fieldErrors: {},
    });
  });

  // GlobalExceptionHandler's envelope: its message and per-field errors are
  // what toasts and forms (applyServerErrors) read.
  it("takes the message and field errors from the server's JSON envelope", async () => {
    answerMe(() =>
      HttpResponse.json(
        {
          success: false,
          status: 409,
          data: null,
          message: "Registration conflict",
          errors: { username: ["That username is taken."] },
        },
        { status: 409 },
      ),
    );

    const { error } = await getMe(makeTestStore(loggedIn));

    expect(error).toEqual({
      status: 409,
      message: "Registration conflict",
      fieldErrors: { username: ["That username is taken."] },
    });
  });

  // A proxy's or Tomcat's HTML error page must not be shown as the message.
  // fetchBaseQuery parses every body as JSON, so an HTML body arrives as a
  // PARSING_ERROR and the HTTP status (502) is lost; toApiError passes that
  // status through. The backend's own errors are always JSON
  // (GlobalExceptionHandler, and SecurityConfig's 401), so only something in
  // front of it sends this.
  it("falls back to the generic message for an HTML body", async () => {
    answerMe(
      () =>
        new HttpResponse("<html><body>Bad Gateway</body></html>", {
          status: 502,
          headers: { "content-type": "text/html" },
        }),
    );

    const { error } = await getMe(makeTestStore(loggedIn));

    expect(error).toEqual({
      status: "PARSING_ERROR",
      message: "Something went wrong. Please try again.",
      fieldErrors: {},
    });
  });

  // JSON that isn't the envelope (a number for `message`) fails the zod
  // parse; neither half of it may leak through as a message or field errors.
  it("falls back to the generic message for JSON that isn't the envelope", async () => {
    answerMe(() =>
      HttpResponse.json({ message: 42, errors: "nope" }, { status: 500 }),
    );

    const { error } = await getMe(makeTestStore(loggedIn));

    expect(error).toEqual({
      status: 500,
      message: "Something went wrong. Please try again.",
      fieldErrors: {},
    });
  });

  // An envelope with no message (a bare error body) still needs words.
  it("falls back to the generic message when the envelope has no message", async () => {
    answerMe(() => HttpResponse.json({ success: false }, { status: 404 }));

    const { error } = await getMe(makeTestStore(loggedIn));

    expect(error?.message).toBe("Something went wrong. Please try again.");
  });
});

describe("logout on 401", () => {
  // The token expired or was revoked (tokenVersion bumped by a password
  // change): the session is dead, and the app must drop it instead of
  // sending a token the server keeps refusing.
  it("logs out on a 401 when the request carried a token", async () => {
    answerMe(() => HttpResponse.json({}, { status: 401 }));
    const store = makeTestStore(loggedIn);

    const { error } = await getMe(store);

    expect(store.getState().auth).toEqual({
      token: null,
      username: null,
      isAuthenticated: false,
    });
    expect(storage.getItem("token")).toBeNull();
    // Still normalised, so the caller can show it
    expect(error).toMatchObject({ status: 401 });
  });

  // A logged-out visitor's request gets a 401 too. If that dispatched logout,
  // the cache reset (store.ts) would refetch, get another 401, and loop
  // forever.
  //
  // The store is already logged out, so its state can't show whether logout
  // ran. The logout reducer's other effect can: it removes the keys from
  // localStorage. Storage still holds a token here (only the store is logged
  // out), so a logout that shouldn't happen shows up as a removeItem call.
  it("does not log out on a 401 when the request carried no token", async () => {
    answerMe(() => HttpResponse.json({}, { status: 401 }));
    const removeItem = vi.spyOn(storage, "removeItem");

    const { error } = await getMe(makeTestStore());

    expect(error).toMatchObject({ status: 401 });
    expect(removeItem).not.toHaveBeenCalled();
  });

  // 403 means "logged in, but not allowed" (someone else's post): the
  // session is fine, and logging out would throw the user out for clicking
  // the wrong thing.
  it("does not log out on a 403 with a token", async () => {
    answerMe(() => HttpResponse.json({}, { status: 403 }));
    const store = makeTestStore(loggedIn);

    const { error } = await getMe(store);

    expect(error).toMatchObject({ status: 403 });
    expect(store.getState().auth.token).toBe("token");
  });
});
