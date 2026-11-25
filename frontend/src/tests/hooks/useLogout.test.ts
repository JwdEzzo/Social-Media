// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { act, screen } from "@testing-library/react";
import { useLogout } from "@/hooks/useLogout";
import { startAt } from "@/tests/support/location-probe";
import { renderHookWithProviders } from "@/tests/support/render";

describe("useLogout", () => {
  // Left on a protected page with the auth slice cleared, the next request
  // would carry no token and the page would show errors instead of the
  // landing page. (What logout resets beyond the auth slice is pinned on the
  // real store in store.test.ts; the test store only has the auth reducer's
  // part.)
  it("clears the auth slice and goes to the landing page", async () => {
    const { result, store } = renderHookWithProviders(useLogout, {
      ...startAt,
      auth: { username: "alice001" },
    });

    act(() => result.current());

    expect(await screen.findByText("at /")).toBeInTheDocument();
    expect(store.getState().auth).toEqual({
      token: null,
      username: null,
      isAuthenticated: false,
    });
  });
});
