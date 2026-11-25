// @vitest-environment jsdom
// (for the usePagedList renderHook tests at the bottom; the pure-function
// tests above them don't need a DOM and run the same in it)
import { describe, expect, it } from "vitest";
import { configureStore } from "@reduxjs/toolkit";
import { createApi, type InfiniteData } from "@reduxjs/toolkit/query";
import { act, renderHook, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { pagedInfiniteQueryOptions } from "@/api/pagination";
import { useGetPostsByUsernameInfiniteQuery } from "@/api/posts/postApi";
import type { PagedModel } from "@/types/api-response";
import {
  flattenPages,
  pagedListErrors,
  usePagedList,
} from "@/hooks/usePagedList";
import { isSettled } from "@/tests/support/cache";
import { aPage, aPost } from "@/tests/support/fixtures";
import { gate } from "@/tests/support/gate";
import { makeTestStore, makeWrapper } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

type Item = { id: number; label: string };

// A real RTK infinite query over a fake server with 3 pages. `failing` lists the
// page numbers that answer with a 500, so each test decides which request breaks.
function setup() {
  const failing = new Set<number>();

  const api = createApi({
    baseQuery: async (page: number) =>
      failing.has(page)
        ? { error: { status: 500, data: "boom" } }
        : {
            data: {
              content: [{ id: page }],
              page: { size: 1, number: page, totalElements: 3, totalPages: 3 },
            } satisfies PagedModel<{ id: number }>,
          },
    endpoints: (build) => ({
      items: build.infiniteQuery<PagedModel<{ id: number }>, void, number>({
        infiniteQueryOptions: pagedInfiniteQueryOptions,
        query: ({ pageParam }) => pageParam,
      }),
    }),
  });

  const store = configureStore({
    reducer: { [api.reducerPath]: api.reducer },
    middleware: (getDefault) => getDefault().concat(api.middleware),
  });

  const initiate = (direction?: "forward") =>
    store.dispatch(api.endpoints.items.initiate(undefined, { direction }));
  const state = () => api.endpoints.items.select()(store.getState());

  return { failing, initiate, state };
}

describe("pagedListErrors (B28)", () => {
  it("a failed load more keeps the loaded pages and is not a list error", async () => {
    const { failing, initiate, state } = setup();
    await initiate();
    failing.add(1);
    await initiate("forward");

    // RTK's own isError is true here: checking it would wipe the list
    expect(state().isError).toBe(true);
    expect(state().data?.pages).toHaveLength(1);
    expect(state().hasNextPage).toBe(true);
    expect(pagedListErrors(state())).toEqual({
      isListError: false,
      isLoadMoreError: true,
    });

    // Retrying the same page clears the error and appends it
    failing.delete(1);
    await initiate("forward");
    expect(state().data?.pages).toHaveLength(2);
    expect(pagedListErrors(state())).toEqual({
      isListError: false,
      isLoadMoreError: false,
    });
  });

  it("a failed first page is a list error", async () => {
    const { failing, initiate, state } = setup();
    failing.add(0);
    await initiate();

    expect(pagedListErrors(state())).toEqual({
      isListError: true,
      isLoadMoreError: false,
    });
  });

  it("a failed refetch after a failed load more is a list error, not a stale load-more one", async () => {
    const { failing, initiate, state } = setup();
    await initiate();
    failing.add(1);
    await initiate("forward");
    expect(pagedListErrors(state()).isLoadMoreError).toBe(true);

    // A refetch (no direction) clears the stored direction, so the flag can't stick
    failing.add(0);
    const refetch = initiate();
    await refetch.refetch();

    expect(pagedListErrors(state())).toEqual({
      isListError: true,
      isLoadMoreError: false,
    });
  });
});

// Builds the infinite-query data shape from each page's ids
function pagesOf(...pages: number[][]): InfiniteData<PagedModel<Item>, number> {
  return {
    pages: pages.map((ids, number) => ({
      content: ids.map((id) => ({ id, label: `page ${number}` })),
      page: { size: 3, number, totalElements: 0, totalPages: pages.length },
    })),
    pageParams: pages.map((_, number) => number),
  };
}

describe("flattenPages (B40)", () => {
  it("lists a row once when a new item pushed it onto the next page", () => {
    // Page 0 loaded [9, 8, 7]; then a new item 10 arrived, so page 1 starts at 7
    const items = flattenPages(pagesOf([9, 8, 7], [7, 6, 5]), "id");

    expect(items.map((item) => item.id)).toEqual([9, 8, 7, 6, 5]);
    // The copy already on screen stays, so the row doesn't move
    expect(items[2].label).toBe("page 0");
  });

  it("keeps every row, in order, when nothing repeats", () => {
    const items = flattenPages(pagesOf([3, 2], [1]), "id");

    expect(items.map((item) => item.id)).toEqual([3, 2, 1]);
  });

  it("is empty before the first page loads", () => {
    expect(flattenPages<Item>(undefined, "id")).toEqual([]);
  });
});

// The hook over a real endpoint (a profile's posts), the way ProfilePage uses
// it. Each user has `totalPages` pages of one post each; the server reports
// 15 posts in all, more than are ever loaded, so totalElements can't be
// confused with items.length. A `held` page ("bob002 1") waits for its gate
// before answering, so a test can act while that request is in flight.
function servePosts(
  totalPages: Record<string, number>,
  held: Record<string, Promise<void>> = {},
) {
  server.use(
    http.get(api("/posts/user/:username"), async ({ request, params }) => {
      const username = params.username as string;
      const number = Number(new URL(request.url).searchParams.get("page"));
      await held[`${username} ${number}`];
      return HttpResponse.json(
        aPage([aPost({ id: number + 1, username })], {
          number,
          totalPages: totalPages[username],
          totalElements: 15,
        }),
      );
    }),
  );
}

function renderPostsList(username: string) {
  const store = makeTestStore({ auth: { username: "alice001" } });
  const rendered = renderHook(
    (props: { username: string }) => {
      const query = useGetPostsByUsernameInfiniteQuery(props.username);
      return { list: usePagedList(query), refetch: query.refetch };
    },
    { initialProps: { username }, wrapper: makeWrapper(store) },
  );
  return { ...rendered, store };
}

describe("usePagedList", () => {
  // A profile header shows "15 posts" while only the first 10 are loaded.
  it("reports the server's total, not the number of rows loaded", async () => {
    servePosts({ bob002: 2 });

    const { result } = renderPostsList("bob002");
    expect(result.current.list.totalElements).toBe(0);

    await waitFor(() => expect(result.current.list.items).toHaveLength(1));
    expect(result.current.list.totalElements).toBe(15);
    expect(result.current.list.hasNextPage).toBe(true);
  });

  // Extended: Virtuoso's endReached and the IntersectionObserver both fire
  // loadMore repeatedly while the user sits at the bottom of the list.
  // Counted in requests because the point is to *not* send: a second page=1
  // request is wasted work, and flattenPages would hide the duplicate rows,
  // so the state alone wouldn't show it. Two things stop it today: the
  // hook's `!isFetchingNextPage` guard, and RTK's own thunk `condition`,
  // which drops a fetch for a cache entry that's already pending. Removing
  // the hook's guard alone doesn't fail this test; it pins the outcome the
  // list relies on, whichever layer provides it.
  it("loads the next page once, however often loadMore is called while it loads", async () => {
    // Arrange: page 1 waits for the test
    const page1 = gate();
    servePosts({ bob002: 2 }, { "bob002 1": page1.opened });
    const recorder = recordRequests();
    const { result } = renderPostsList("bob002");
    await waitFor(() => expect(result.current.list.items).toHaveLength(1));

    // Act
    act(() => result.current.list.loadMore());
    await waitFor(() =>
      expect(result.current.list.isFetchingNextPage).toBe(true),
    );
    act(() => result.current.list.loadMore());
    page1.open();
    await waitFor(() => expect(result.current.list.items).toHaveLength(2));

    // Assert
    expect(recorder.requests.map((r) => r.query.page)).toEqual(["0", "1"]);
    expect(result.current.list.hasNextPage).toBe(false);
  });

  // Same reason as above, at the end of the list: loadMore keeps firing at
  // the bottom, and asking for a page past the last one is a wasted request.
  // Also doubly guarded: the hook checks hasNextPage, and RTK returns the
  // loaded pages without a request when getNextPageParam gives undefined.
  it("sends nothing when there is no next page", async () => {
    servePosts({ bob002: 1 });
    const recorder = recordRequests();
    const { result, store } = renderPostsList("bob002");
    await waitFor(() => expect(result.current.list.items).toHaveLength(1));

    act(() => result.current.list.loadMore());

    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.requests.map((r) => r.query.page)).toEqual(["0"]);
  });

  // The list swaps its rows for a spinner only while the first page loads.
  // During a load more the rows must stay (the spinner goes at the bottom),
  // or the list would blank and lose the scroll position.
  it("isLoadingFirstPage is false while the next page loads", async () => {
    const page1 = gate();
    servePosts({ bob002: 2 }, { "bob002 1": page1.opened });
    const { result } = renderPostsList("bob002");
    expect(result.current.list.isLoadingFirstPage).toBe(true);
    await waitFor(() =>
      expect(result.current.list.isLoadingFirstPage).toBe(false),
    );

    act(() => result.current.list.loadMore());

    await waitFor(() =>
      expect(result.current.list.isFetchingNextPage).toBe(true),
    );
    expect(result.current.list.isLoadingFirstPage).toBe(false);
    page1.open();
    await waitFor(() => expect(result.current.list.items).toHaveLength(2));
  });

  // Same for a refetch (a mutation elsewhere invalidated the list): the rows
  // stay on screen while it reloads in the background.
  it("isLoadingFirstPage is false during a refetch", async () => {
    // Arrange: the first load answers at once, the refetch waits
    let calls = 0;
    const refetched = gate();
    server.use(
      http.get(api("/posts/user/bob002"), async () => {
        calls += 1;
        if (calls > 1) await refetched.opened;
        return HttpResponse.json(aPage([aPost({ username: "bob002" })]));
      }),
    );
    const { result, store } = renderPostsList("bob002");
    await waitFor(() => expect(result.current.list.items).toHaveLength(1));

    // Act
    act(() => {
      void result.current.refetch();
    });

    // Assert
    await waitFor(() => expect(calls).toBe(2));
    expect(result.current.list.isLoadingFirstPage).toBe(false);
    expect(result.current.list.items).toHaveLength(1);
    refetched.open();
    await waitFor(() => expect(isSettled(store)).toBe(true));
  });

  // Extended: opening another profile from a profile keeps the same hook
  // mounted with a new username. RTK's `data` still holds bob's pages (the
  // last successful result) until carol's arrive; only `currentData` is
  // cleared. A flag built on `data` would stay false, and carol's profile
  // would draw bob's posts instead of a spinner.
  it("isLoadingFirstPage is true again when the username changes", async () => {
    // Arrange: bob's list is loaded; carol's first page waits for the test
    const carolPage0 = gate();
    servePosts({ bob002: 1, carol003: 1 }, { "carol003 0": carolPage0.opened });
    const { result, rerender } = renderPostsList("bob002");
    await waitFor(() =>
      expect(result.current.list.isLoadingFirstPage).toBe(false),
    );

    // Act
    rerender({ username: "carol003" });

    // Assert
    await waitFor(() =>
      expect(result.current.list.isLoadingFirstPage).toBe(true),
    );
    carolPage0.open();
    await waitFor(() =>
      expect(result.current.list.items.map((post) => post.username)).toEqual([
        "carol003",
      ]),
    );
    expect(result.current.list.isLoadingFirstPage).toBe(false);
  });
});
