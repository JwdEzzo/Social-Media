// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { http, HttpResponse } from "msw";
import { screen } from "@testing-library/react";
import { useParams } from "react-router-dom";
import { userApi } from "@/api/users/userApi";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import { aCurrentUser, aPage } from "@/tests/support/fixtures";
import { makeTestStore, renderWithProviders } from "@/tests/support/render";
import {
  api,
  recordRequests,
  server,
  unhandledRequests,
} from "@/tests/support/server";

// Checks the test setup itself (setup.ts and src/tests/support) in jsdom.
// smoke-node.test.ts checks the same msw round trip in node.

describe("msw in jsdom", () => {
  // In jsdom, RTK Query's fetchBaseQuery builds a Node Request with jsdom's
  // AbortSignal, which some Node versions reject. If this fails with
  // "Expected signal to be an instance of AbortSignal", setup.ts needs a fix.
  it("answers an RTK Query request sent through the real base query", async () => {
    server.use(
      http.get(api("/users/me"), () => HttpResponse.json(aCurrentUser())),
    );
    const store = makeTestStore({ auth: { username: "alice001" } });

    const result = await store.dispatch(
      userApi.endpoints.getCurrentUser.initiate("alice001"),
    );

    expect(result.data?.email).toBe("alice001@example.com");
  });

  // Without onUnhandledRequest: "error", a forgotten handler would let the
  // request through to whatever runs on localhost:8080, or hang.
  it("rejects a request that no handler answers, and reports it", async () => {
    await expect(fetch(api("/not-mocked"))).rejects.toThrow();

    // setup.ts fails the test while this holds a request; take it out, since
    // this one was sent on purpose.
    expect(unhandledRequests.splice(0)).toEqual([
      "GET http://localhost:8080/api/instagram/not-mocked",
    ]);
  });

  // The bearer token comes from the store renderWithProviders preloads, so a
  // logged-in viewer's requests are authenticated the way the app's are.
  it("records each request's method, path, query and authorization header", async () => {
    server.use(http.get(api("/users"), () => HttpResponse.json(aPage([]))));
    const recorder = recordRequests();
    const store = makeTestStore({ auth: { username: "alice001" } });

    await store.dispatch(userApi.endpoints.getUsers.initiate(undefined));

    const [request] = await recorder.settled();
    expect(request).toMatchObject({
      method: "GET",
      path: "/users",
      query: { page: "0", size: "10" },
      authorization: "Bearer token",
    });
  });
});

describe("renderWithProviders", () => {
  function Probe() {
    const { username } = useParams();
    const { loggedInUser } = useCurrentUser();
    return (
      <p>
        {username} seen by {loggedInUser?.email ?? "loading"}
      </p>
    );
  }

  // The route param proves the Routes/Route wrapping; the email proves the
  // logged-in viewer's /users/me query ran against msw through the store.
  it("renders a routed component for a logged-in viewer", async () => {
    server.use(
      http.get(api("/users/me"), () => HttpResponse.json(aCurrentUser())),
    );

    renderWithProviders(<Probe />, {
      route: "/users/bob002",
      path: "/users/:username",
      auth: { username: "alice001" },
    });

    expect(
      await screen.findByText("bob002 seen by alice001@example.com"),
    ).toBeInTheDocument();
  });
});
