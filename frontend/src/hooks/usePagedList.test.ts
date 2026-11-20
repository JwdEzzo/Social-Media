import { describe, expect, it } from "vitest";
import { configureStore } from "@reduxjs/toolkit";
import { createApi } from "@reduxjs/toolkit/query";
import { pagedInfiniteQueryOptions } from "@/api/pagination";
import type { PagedModel } from "@/types/api-response";
import { pagedListErrors } from "@/hooks/usePagedList";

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
