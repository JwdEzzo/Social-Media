import "@testing-library/jest-dom/vitest";
import { afterAll, afterEach, beforeAll } from "vitest";
import { cleanup } from "@testing-library/react";
import {
  server,
  stopRecorders,
  unhandledRequests,
} from "@/tests/support/server";

// Vitest `globals` is off, so RTL can't register its own automatic cleanup.
afterEach(cleanup);

// An unmocked request must fail the test. "error" makes msw reject the
// fetch, but RTK Query turns that into a FETCH_ERROR a test may never look
// at, so afterEach also fails on unhandledRequests.

beforeAll(() => server.listen({ onUnhandledRequest: "error" }));
afterEach(() => {
  server.resetHandlers();
  stopRecorders();
  const requests = unhandledRequests.splice(0);
  if (requests.length > 0) {
    throw new Error(
      `Requests with no msw handler (add one with server.use):\n  ${requests.join("\n  ")}`,
    );
  }
});
afterAll(() => server.close());
