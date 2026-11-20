import { useCallback, useMemo } from "react";
import type { InfiniteData } from "@reduxjs/toolkit/query";
import type { PagedModel } from "@/types/api-response";

// The parts of an RTK infinite query result that pagination needs
interface PagedQueryResult<T> {
  data?: InfiniteData<PagedModel<T>, number>;
  currentData?: InfiniteData<PagedModel<T>, number>;
  isFetching: boolean;
  isError: boolean;
  hasNextPage: boolean;
  isFetchingNextPage: boolean;
  // Always set at runtime (the hook spreads the endpoint selector's result), but
  // RTK 2.9's React hook types leave it out, hence optional
  isFetchNextPageError?: boolean;
  fetchNextPage: () => unknown;
}

// Splits RTK's single isError into "the list failed" and "only load more failed".
// A failed fetchNextPage sets isError too, while keeping the pages already loaded.
export function pagedListErrors({
  isError,
  isFetchNextPageError = false,
}: Pick<PagedQueryResult<unknown>, "isError" | "isFetchNextPageError">) {
  return {
    isListError: isError && !isFetchNextPageError,
    isLoadMoreError: isFetchNextPageError,
  };
}

// What usePagedList returns; documented on the hook
export interface PagedList<T> {
  items: T[];
  loadMore: () => void;
  hasNextPage: boolean;
  isFetchingNextPage: boolean;
  isListError: boolean;
  isLoadMoreError: boolean;
  isLoadingFirstPage: boolean;
  totalElements: number;
}

// The fields of T that can identify a row ("id", "requestId", ...)
type IdKey<T> = {
  [K in keyof T]-?: T[K] extends number | string ? K : never;
}[keyof T];

// Every loaded page in one array, each id once. Pages are offsets into a live list:
// an item added at the top between two loads pushes the last row of one page onto
// the start of the next, which would list it twice (and give React a duplicate key).
// The first copy is kept, so a row already on screen doesn't move.
export function flattenPages<T>(
  data: InfiniteData<PagedModel<T>, number> | undefined,
  idKey: IdKey<T>,
): T[] {
  const seen = new Set<T[IdKey<T>]>();
  const items: T[] = [];

  for (const page of data?.pages ?? []) {
    for (const item of page.content) {
      if (!seen.has(item[idKey])) {
        seen.add(item[idKey]);
        items.push(item);
      }
    }
  }

  return items;
}

/**
 * Turns an infinite query result into what a list renders:
 * - items: every loaded page flattened into one array, memoized so its identity only
 *   changes when a page is added or refetched
 * - loadMore: fetches the next page; the guards stop duplicate requests when it's
 *   called repeatedly (Virtuoso's endReached, an IntersectionObserver, ...)
 * - isLoadingFirstPage: true while the first page for the current arg is loading,
 *   including when the arg changes (e.g. a new search); false during loadMore and refetches
 * - totalElements: the server-side total, not just what's loaded
 * - isListError: the list itself failed (first page or a refetch) - show a full error.
 *   Use this instead of the query's isError, which is also true when only "load more"
 *   failed and would throw away the pages already on screen.
 * - isLoadMoreError: only the next page failed - keep the list and offer an inline
 *   retry (LoadMoreTrigger's isError) instead of re-requesting it automatically
 *
 * Rows are de-duplicated by `id`. Rows without one name their id field instead,
 * e.g. usePagedList(requestsQuery, "requestId"); a field name, not a function, so
 * passing it inline doesn't change `items` on every render.
 */
export function usePagedList<T extends { id: number | string }>(
  query: PagedQueryResult<T>,
): PagedList<T>;
export function usePagedList<T>(
  query: PagedQueryResult<T>,
  idKey: IdKey<T>,
): PagedList<T>;
export function usePagedList<T>(
  {
    data,
    currentData,
    isFetching,
    isError,
    hasNextPage,
    isFetchingNextPage,
    isFetchNextPageError,
    fetchNextPage,
  }: PagedQueryResult<T>,
  // Only reachable without an idKey when T has an `id` (first overload)
  idKey = "id" as IdKey<T>,
): PagedList<T> {
  const items = useMemo(() => flattenPages(data, idKey), [data, idKey]);

  const loadMore = useCallback(() => {
    if (hasNextPage && !isFetchingNextPage) fetchNextPage();
  }, [hasNextPage, isFetchingNextPage, fetchNextPage]);

  return {
    items,
    loadMore,
    hasNextPage,
    isFetchingNextPage,
    ...pagedListErrors({ isError, isFetchNextPageError }),
    isLoadingFirstPage: isFetching && !currentData,
    totalElements: data?.pages[0]?.page.totalElements ?? 0,
  };
}

// data = {
//   pages: [
//     { content: [post1, ...post10],  page: { number: 0, totalPages: 4, totalElements: 37 } },
//     { content: [post11, ...post20], page: { number: 1, ... } },
//   ],
//   pageParams: [0, 1],
// }
