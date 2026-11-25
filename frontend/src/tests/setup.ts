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

// msw: an unmocked request must fail the test, not hang or reach a real
// backend on localhost. "error" makes msw reject that fetch, but RTK Query
// turns a rejected fetch into an ordinary FETCH_ERROR result, which a test
// might never look at. So every unhandled request is also collected here and
// fails the test in afterEach (server.ts collects them).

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
