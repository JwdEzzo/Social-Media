import { describe, expect, it } from "vitest";
import { http, HttpResponse } from "msw";
import { pagedInfiniteQueryOptions } from "@/api/pagination";
import { userApi } from "@/api/users/userApi";
import { aPage, aUser } from "@/tests/support/fixtures";
import { makeTestStore } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// Shared by every infinite query, so tested once here rather than per endpoint.

describe("pagedInfiniteQueryOptions.getNextPageParam", () => {
  const next = pagedInfiniteQueryOptions.getNextPageParam;
  const meta = (number: number, totalPages: number) =>
    aPage([], { number, totalPages });

  // Spring's page numbers are zero-based and totalPages is a count: an
  // off-by-one either asks for a page past the end (an empty page and a
  // spinner that never stops) or never loads the last one.
  it.each([
    [0, 3, 1],
    [1, 3, 2],
    [2, 3, undefined], // the last page
    [0, 1, undefined], // a single page
    [0, 0, undefined], // an empty list
  ])("page %i of %i -> next page %s", (number, totalPages, expected) => {
    expect(next(meta(number, totalPages))).toBe(expected);
  });

  it("starts at Spring's page 0", () => {
    expect(pagedInfiniteQueryOptions.initialPageParam).toBe(0);
  });
});

describe("an infinite query using the options", () => {
  // End to end through RTK Query: the first request asks for page 0, the next
  // for page 1, and once the last page is in, hasNextPage is false so the
  // load-more trigger stops asking.
  it("asks for the next page number and stops after the last page", async () => {
    // Arrange: two pages of users, answered by the requested page number
    server.use(
      http.get(api("/users"), ({ request }) => {
        const page = Number(new URL(request.url).searchParams.get("page"));
        return HttpResponse.json(
          aPage([aUser({ id: page + 1 })], {
            number: page,
            totalPages: 2,
            totalElements: 2,
          }),
        );
      }),
    );
    const recorder = recordRequests();
    const store = makeTestStore();
    const select = userApi.endpoints.getUsers.select(undefined);

    // Act: load the first page, then the next one
    const subscription = store.dispatch(
      userApi.endpoints.getUsers.initiate(undefined),
    );
    await subscription;
    expect(select(store.getState()).hasNextPage).toBe(true);
    // What the hook's fetchNextPage dispatches
    await store.dispatch(
      userApi.endpoints.getUsers.initiate(undefined, { direction: "forward" }),
    );

    // Assert
    expect(recorder.requests.map((r) => r.query.page)).toEqual(["0", "1"]);
    expect(select(store.getState()).hasNextPage).toBe(false);
    expect(
      select(store.getState()).data?.pages.flatMap((p) => p.content),
    ).toHaveLength(2);
    subscription.unsubscribe();
  });
});
