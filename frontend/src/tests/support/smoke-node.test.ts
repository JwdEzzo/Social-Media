import { describe, expect, it } from "vitest";
import { http, HttpResponse } from "msw";
import { userApi } from "@/api/users/userApi";
import { aCurrentUser } from "@/tests/support/fixtures";
import { makeTestStore } from "@/tests/support/render";
import { api, server } from "@/tests/support/server";

// The node half of smoke.test.tsx: utils, API, slice and store tests run in
// node, so msw must intercept Node's own fetch too.
describe("msw in node", () => {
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
});
