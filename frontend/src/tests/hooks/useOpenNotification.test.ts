// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("sonner", () => ({ toast: { error: vi.fn() } }));

import { act, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { toast } from "sonner";
import { useOpenNotification } from "@/hooks/useOpenNotification";
import { isSettled } from "@/tests/support/cache";
import { aCurrentUser, aNotification } from "@/tests/support/fixtures";
import { gate } from "@/tests/support/gate";
import { startAt } from "@/tests/support/location-probe";
import { renderHookWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

const options = { ...startAt, auth: { username: "alice001" } };

beforeEach(() => {
  vi.mocked(toast.error).mockClear();
  // useNavigateToProfile reads useCurrentUser, which loads /users/me
  server.use(
    http.get(api("/users/me"), () =>
      HttpResponse.json(aCurrentUser({ username: "alice001" })),
    ),
  );
});

// aNotification's sender is bob002, so opening one lands on /users/bob002
describe("useOpenNotification", () => {
  // Extended: the hook's contract (its doc comment) is "mark read, then
  // open", with the mark awaited. The other tests only see the end state,
  // which is the same if the hook navigated first and marked in the
  // background. So the PUT's response is held, and the test checks that
  // nothing has navigated while it's in flight.
  it("marks an unread notification read, then opens the sender's profile", async () => {
    // Arrange
    const response = gate();
    server.use(
      http.put(api("/notifications/mark-as-read/7"), async () => {
        await response.opened;
        return HttpResponse.json(null);
      }),
    );
    const recorder = recordRequests();
    const { result, store } = renderHookWithProviders(
      useOpenNotification,
      options,
    );
    const notification = aNotification({ id: 7, isRead: false });

    // step: click; the PUT goes out and the hook waits for it
    let opened!: Promise<void>;
    act(() => {
      opened = result.current(notification);
    });
    await waitFor(() =>
      expect(recorder.calls).toContain("PUT /notifications/mark-as-read/7"),
    );
    expect(screen.queryByText(/^at /)).not.toBeInTheDocument();

    // step: the PUT answers; only now does the profile open
    response.open();
    await act(() => opened);
    expect(await screen.findByText("at /users/bob002")).toBeInTheDocument();
    expect(toast.error).not.toHaveBeenCalled();
    await waitFor(() => expect(isSettled(store)).toBe(true));
  });

  // A read row is clicked as often as an unread one. Marking it again would
  // be a wasted PUT and a refetch of the whole notification list. Checked
  // after the store settles: a started mutation would be pending in it.
  it("only opens the profile for a read notification", async () => {
    const recorder = recordRequests();
    const { result, store } = renderHookWithProviders(
      useOpenNotification,
      options,
    );
    const notification = aNotification({ id: 7, isRead: true });

    await act(() => result.current(notification));

    expect(await screen.findByText("at /users/bob002")).toBeInTheDocument();
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls).toEqual(["GET /users/me"]);
  });

  // The user asked to see bob's profile; a failed mark mustn't strand them
  // on the list, and mustn't throw out of the click handler either. The
  // toast tells them the row is still unread.
  it("still opens the profile when the mark fails, and toasts", async () => {
    server.use(
      http.put(api("/notifications/mark-as-read/7"), () =>
        HttpResponse.json(
          { message: "Notification not found." },
          { status: 404 },
        ),
      ),
    );
    const { result, store } = renderHookWithProviders(
      useOpenNotification,
      options,
    );
    const notification = aNotification({ id: 7, isRead: false });

    await act(() =>
      expect(result.current(notification)).resolves.toBeUndefined(),
    );

    expect(await screen.findByText("at /users/bob002")).toBeInTheDocument();
    expect(toast.error).toHaveBeenCalledWith(
      "Couldn't mark the notification as read.",
      { description: "Notification not found." },
    );
    await waitFor(() => expect(isSettled(store)).toBe(true));
  });
});
