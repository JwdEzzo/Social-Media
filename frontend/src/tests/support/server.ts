import { setupServer } from "msw/node";
import { API_BASE_URL } from "@/api/config";

// One msw server for the suite, with no default handlers: each test declares its
// responses with `server.use(...)`, and an unanswered request fails the test. It
// patches fetch, so the real api slices run.
export const server = setupServer();

// Requests no handler answered, as "GET http://...". setup.ts fails the test in
// afterEach while this is non-empty, then empties it. A test that sends one on
// purpose takes it out with `unhandledRequests.splice(0)`.
export const unhandledRequests: string[] = [];
server.events.on("request:unhandled", ({ request }) => {
  unhandledRequests.push(`${request.method} ${request.url}`);
});

// The app's own base URL, so handlers match whatever VITE_API_URL the suite runs with
const BASE_URL = API_BASE_URL;
const BASE_PATH = new URL(BASE_URL).pathname;

// The absolute URL of an endpoint, for handlers: http.get(api("/users/me"), ...)
export function api(path: string): string {
  return `${BASE_URL}${path}`;
}

export interface RecordedRequest {
  method: string;
  // Without the /api/instagram prefix: "/posts/3/likes"
  path: string;
  // The query string as an object: { page: "0", size: "10", sort: "createdAt,desc" }
  query: Record<string, string>;
  authorization: string | null;
  // JSON bodies parsed, multipart bodies as FormData, others as text, no body
  // as undefined. Filled in asynchronously: await `settled()` before reading it.
  body: unknown;
}

// Records every request in order. Call it before the code under test; `clear()`
// drops the initial loads, so a test sees only what a mutation refetched. setup.ts
// stops every recorder after each test.
type StartListener = Parameters<typeof server.events.on<"request:start">>[1];
const activeRecorders = new Set<StartListener>();

export function stopRecorders() {
  for (const listener of activeRecorders) {
    server.events.removeListener("request:start", listener);
  }
  activeRecorders.clear();
}

export function recordRequests() {
  const requests: RecordedRequest[] = [];
  const pendingBodies: Promise<void>[] = [];

  const listener: StartListener = ({ request }) => {
    const url = new URL(request.url);
    const entry: RecordedRequest = {
      method: request.method,
      path: url.pathname.replace(BASE_PATH, ""),
      query: Object.fromEntries(url.searchParams),
      authorization: request.headers.get("authorization"),
      body: undefined,
    };
    requests.push(entry);
    pendingBodies.push(
      readBody(request.clone()).then((body) => {
        entry.body = body;
      }),
    );
  };
  server.events.on("request:start", listener);
  activeRecorders.add(listener);

  return {
    requests,
    // "GET /posts/3/likes", one per request: the compact form to assert on
    get calls() {
      return requests.map((r) => `${r.method} ${r.path}`);
    },
    clear() {
      requests.length = 0;
      pendingBodies.length = 0;
    },
    settled: () => Promise.all(pendingBodies).then(() => requests),
  };
}

async function readBody(request: Request): Promise<unknown> {
  const type = request.headers.get("content-type") ?? "";
  if (type.includes("application/json")) return request.json();
  if (type.includes("multipart/form-data")) return request.formData();
  const text = await request.text();
  return text === "" ? undefined : text;
}
