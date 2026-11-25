// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen } from "@testing-library/react";
import { Route, Routes } from "react-router-dom";
import { ProtectedRoute } from "@/auth/ProtectedRoute";
import { renderWithProviders } from "@/tests/support/render";

// The guard in front of every logged-in page (App.tsx uses it as a layout
// route). "/" is the login page. Both ways of using it are tested: as a
// layout route (renders the matched child through <Outlet />) and wrapping
// an element directly.

function GuardedRoutes() {
  return (
    <Routes>
      <Route path="/" element={<p>login page</p>} />
      <Route element={<ProtectedRoute />}>
        <Route path="/me" element={<p>my profile</p>} />
      </Route>
      <Route
        path="/notifications"
        element={
          <ProtectedRoute>
            <p>my notifications</p>
          </ProtectedRoute>
        }
      />
    </Routes>
  );
}

describe("ProtectedRoute", () => {
  // A logged-out visitor on a private page would get a page full of 401s
  // (and its error states); the guard sends them to log in instead.
  it.each(["/me", "/notifications"])(
    "sends a logged-out visitor on %s to the login page",
    async (route) => {
      // Act
      renderWithProviders(<GuardedRoutes />, { route });

      // Assert
      expect(await screen.findByText("login page")).toBeInTheDocument();
      expect(screen.queryByText(/^my /)).toBeNull();
    },
  );

  // The other half: a logged-in user gets the page, as a layout route's
  // child and as a wrapped element. A guard that always redirected would
  // pass the test above.
  it.each([
    ["/me", "my profile"],
    ["/notifications", "my notifications"],
  ])("renders %s for a logged-in user", async (route, page) => {
    // Act
    renderWithProviders(<GuardedRoutes />, {
      route,
      auth: { username: "alice001" },
    });

    // Assert
    expect(await screen.findByText(page)).toBeInTheDocument();
    expect(screen.queryByText("login page")).toBeNull();
  });
});
