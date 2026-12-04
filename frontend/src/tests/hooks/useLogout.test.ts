// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { act, screen } from "@testing-library/react";
import { useLogout } from "@/hooks/useLogout";
import { startAt } from "@/tests/support/location-probe";
import { renderHookWithProviders } from "@/tests/support/render";

describe("useLogout", () => {
  // With the auth slice cleared on a protected page, the next request has no
  // token and the page shows errors. (The full logout reset is pinned on the
  // real store in store.test.ts.)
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
