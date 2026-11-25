import { expect, vi } from "vitest";
import type { ThunkAction, UnknownAction } from "@reduxjs/toolkit";
import { http, HttpResponse } from "msw";
import type { TestStore } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";
import { aPage } from "@/tests/support/fixtures";

// Helpers for cache-invalidation tests, the technique followApi.test.ts uses
// with its fetch stub: subscribe to the queries a mounted page would have,
// run a mutation, and look at exactly which of them refetched.
//
// The thing under test is each endpoint's providesTags / invalidatesTags, so
// the response bodies don't matter: every request gets an empty page.

// Answers every request to the API with an empty PagedModel, whatever its
// method or path. Cache tests only look at which requests were sent.
export function answerEveryRequest() {
  server.use(http.all(api("/*"), () => HttpResponse.json(aPage([]))));
}

// No query or mutation of the shared api is in flight. Exported for tests
// that must act between a mutation and its refetches (see userApi.test.ts).
export function isSettled(store: TestStore) {
  const { queries, mutations } = store.getState().api;
  return [...Object.values(queries), ...Object.values(mutations)].every(
    (entry) => entry?.status !== "pending",
  );
}

// Any query or mutation thunk from `endpoints.x.initiate(...)`. Typed by hand:
// Parameters<dispatch> picks the plain-action overload.
// eslint-disable-next-line @typescript-eslint/no-explicit-any
type Dispatchable = ThunkAction<PromiseLike<unknown>, any, any, UnknownAction>;

// Starts the given queries (as subscriptions that stay open, like mounted
// components) and waits for their first loads, then runs `mutation` and waits
// for the refetches it caused to finish.
//
// Returns the mutation's own request and the refetches as sorted
// "METHOD /path" strings. Waiting for the store to settle, rather than for a
// request count, means an unexpected extra refetch is caught too: RTK Query
// starts every invalidated refetch as the mutation's fulfilled action is
// handled, before `dispatch(mutation)` resolves.
export async function refetchesAfter(
  store: TestStore,
  queries: Dispatchable[],
  mutation: Dispatchable,
) {
  const recorder = recordRequests();
  await Promise.all(queries.map((query) => store.dispatch(query)));
  recorder.clear();

  await store.dispatch(mutation);
  await vi.waitFor(() => expect(isSettled(store)).toBe(true));

  const [sent, ...refetched] = recorder.calls;
  return { sent, refetched: refetched.sort() };
}

// Dispatches one query or mutation and returns the single request it sent,
// body included, for request-shape tests.
export async function requestSentBy(store: TestStore, action: Dispatchable) {
  const recorder = recordRequests();
  await store.dispatch(action);
  const requests = await recorder.settled();
  expect(requests).toHaveLength(1);
  return requests[0];
}
