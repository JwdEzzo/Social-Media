import { describe, expect, it, vi } from "vitest";
import { renderToStaticMarkup } from "react-dom/server";
import { configureStore } from "@reduxjs/toolkit";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { api } from "@/api/api";
import { UserProfilePageRouted } from "@/Pages/ProfilePages/UserProfilePage";

// Stand-ins that print what they were given, so the markup shows which view the
// route chose. A real <Navigate> navigates in an effect, which never runs on the server.
vi.mock("@/Pages/ProfilePages/ProfilePage", () => ({
  default: ({ isOwnProfile }: { isOwnProfile: boolean }) =>
    `profile isOwnProfile=${isOwnProfile}`,
}));
vi.mock("react-router-dom", async (importOriginal) => ({
  ...(await importOriginal<typeof import("react-router-dom")>()),
  Navigate: ({ to, replace }: { to: string; replace?: boolean }) =>
    `navigate to=${to} replace=${replace}`,
}));

// Server-renders /users/<username> with `loggedInUsername` in the auth slice
// (null = logged out).
function renderUserProfile(username: string, loggedInUsername: string | null) {
  const store = configureStore({
    reducer: {
      [api.reducerPath]: api.reducer,
      auth: () => ({
        token: loggedInUsername ? "token" : null,
        username: loggedInUsername,
        isAuthenticated: loggedInUsername !== null,
      }),
    },
    middleware: (getDefault) => getDefault().concat(api.middleware),
  });

  return renderToStaticMarkup(
    <Provider store={store}>
      <MemoryRouter initialEntries={[`/users/${username}`]}>
        <Routes>
          <Route path="/users/:username" element={<UserProfilePageRouted />} />
        </Routes>
      </MemoryRouter>
    </Provider>,
  );
}

describe("/users/:username", () => {
  it("redirects to /me, replacing the history entry, for your own username", () => {
    expect(renderUserProfile("alice", "alice")).toBe(
      "navigate to=/me replace=true",
    );
  });

  it("renders the other-user view for someone else", () => {
    expect(renderUserProfile("bob", "alice")).toBe(
      "profile isOwnProfile=false",
    );
  });

  it("renders the other-user view when logged out", () => {
    expect(renderUserProfile("alice", null)).toBe("profile isOwnProfile=false");
  });
});
