import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { http, HttpResponse } from "msw";
import { authApi } from "@/api/auth/authApi";
import { makeTestStore } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";
import { memoryStorage } from "@/tests/support/storage";

beforeEach(() => {
  vi.stubGlobal("localStorage", memoryStorage());
});
afterEach(() => {
  vi.unstubAllGlobals();
});

describe("login", () => {
  // The credentials go as JSON to /users/login. A form-encoded body or a
  // renamed key is a 400 on the server, and nobody can log in.
  it("posts the credentials as JSON to /users/login", async () => {
    server.use(
      http.post(api("/users/login"), () =>
        HttpResponse.json({ token: "jwt", username: "alice001" }),
      ),
    );
    const recorder = recordRequests();

    const result = await makeTestStore().dispatch(
      authApi.endpoints.login.initiate({
        username: "alice001",
        password: "Secret123",
      }),
    );

    const [request] = await recorder.settled();
    expect(request).toMatchObject({
      method: "POST",
      path: "/users/login",
      body: { username: "alice001", password: "Secret123" },
    });
    expect(result.data).toEqual({ token: "jwt", username: "alice001" });
  });

  // A wrong password is a 401. authApi exists so that this 401 doesn't go
  // through baseQueryWithReauth: from there, a viewer who still had a
  // session (logging in as someone else on the same tab) would be logged out
  // by mistyping the other account's password.
  it("does not log out on a 401 for a wrong password", async () => {
    server.use(
      http.post(api("/users/login"), () =>
        HttpResponse.json(
          { success: false, status: 401, message: "Bad credentials" },
          { status: 401 },
        ),
      ),
    );
    const store = makeTestStore({ auth: { username: "alice001" } });

    const result = await store.dispatch(
      authApi.endpoints.login.initiate({
        username: "bob002",
        password: "wrong",
      }),
    );

    expect(store.getState().auth.token).toBe("token");
    // The raw fetchBaseQuery error, not an ApiError: describeLoginError gets
    // this shape. It reads `status` (fine) and a top-level `message`, which
    // this shape doesn't have, so the server's text is lost (B56).
    expect(result.error).toEqual({
      status: 401,
      data: { success: false, status: 401, message: "Bad credentials" },
    });
  });
});
