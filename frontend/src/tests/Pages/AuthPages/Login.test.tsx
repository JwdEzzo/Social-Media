// @vitest-environment jsdom
import { afterEach, describe, expect, it } from "vitest";
import { screen } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import Login from "@/Pages/AuthPages/Login";
import { INVALID_CREDENTIALS_MESSAGE } from "@/utils/login-error";
import { aLoginResponse } from "@/tests/support/fixtures";
import { startAt } from "@/tests/support/location-probe";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// Where a failed login's message goes is describeLoginError's decision
// (login-error.test.ts); these tests check the form shows it there. A
// field's error is found as that input's accessible description (the form
// links the message to the input with aria-describedby), the banner by its
// alert role.

afterEach(() => localStorage.clear());

function serveLogin(response: () => Response) {
  server.use(http.post(api("/users/login"), response));
}

async function logIn(
  user: ReturnType<typeof renderWithProviders>["user"],
  username: string,
  password: string,
) {
  await user.type(screen.getByLabelText("Username"), username);
  await user.type(screen.getByLabelText("Password"), password);
  await user.click(screen.getByRole("button", { name: "Log In" }));
}

describe("Login", () => {
  // Wrong credentials belong under the password, as the one field to fix;
  // the banner stays for problems that aren't the user's typing.
  it("shows the invalid-credentials message under the password on a 401", async () => {
    // Arrange
    serveLogin(() =>
      HttpResponse.json({ message: "Bad credentials" }, { status: 401 }),
    );
    const { user } = renderWithProviders(<Login />, startAt);

    // Act
    await logIn(user, "alice001", "wrong-password");

    // Assert
    const password = screen.getByLabelText("Password");
    expect(
      await screen.findByText(INVALID_CREDENTIALS_MESSAGE),
    ).toBeInTheDocument();
    expect(password).toHaveAttribute("aria-invalid", "true");
    expect(password).toHaveAccessibleDescription(INVALID_CREDENTIALS_MESSAGE);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  // The login throttle (429) isn't a wrong password: telling the user so
  // would send them retyping a correct password into a lockout. It goes in
  // the banner (which text it shows is the B56 test below).
  it("puts a 429 in the banner and leaves the password alone", async () => {
    // Arrange
    serveLogin(() =>
      HttpResponse.json(
        { message: "Too many login attempts. Try again in a minute." },
        { status: 429 },
      ),
    );
    const { user } = renderWithProviders(<Login />, startAt);

    // Act
    await logIn(user, "alice001", "secret-password");

    // Assert
    expect(await screen.findByRole("alert")).toBeInTheDocument();
    expect(screen.getByLabelText("Password")).toHaveAttribute(
      "aria-invalid",
      "false",
    );
    expect(screen.queryByText(INVALID_CREDENTIALS_MESSAGE)).toBeNull();
  });

  // Extended: the banner should carry the server's own message ("try again
  // in a minute" is the useful part). It shows "Couldn't log in. Please try
  // again." instead: authApi's plain fetchBaseQuery hands the component
  // RTK's raw error, `{ status, data: { message } }`, and
  // describeLoginError's getErrorMessage reads a top-level `message`, which
  // only the normalised ApiError has. login-error.test.ts passes because it
  // feeds describeLoginError ApiError-shaped objects, a shape this endpoint
  // never produces.
  it.skip("B56: a 429 shows the server's throttle message, not the generic fallback", async () => {
    // Arrange
    serveLogin(() =>
      HttpResponse.json(
        { message: "Too many login attempts. Try again in a minute." },
        { status: 429 },
      ),
    );
    const { user } = renderWithProviders(<Login />, startAt);

    // Act
    await logIn(user, "alice001", "secret-password");

    // Assert
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Too many login attempts. Try again in a minute.",
    );
  });

  // The token must land in the store (for this session's requests) and in
  // localStorage (for the next page load), and the user goes to their
  // feed under the username the server answered with.
  it("stores the token and opens the home feed on success", async () => {
    // Arrange
    serveLogin(() => HttpResponse.json(aLoginResponse()));
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(<Login />, startAt);

    // Act
    await logIn(user, "alice001", "secret-password");

    // Assert
    expect(await screen.findByText("at /home/alice001")).toBeInTheDocument();
    expect(store.getState().auth).toEqual({
      token: "jwt-alice",
      username: "alice001",
      isAuthenticated: true,
    });
    expect(localStorage.getItem("token")).toBe("jwt-alice");
    expect(recorder.calls).toEqual(["POST /users/login"]);
  });

  // Extended: the login form's only client-side check is "both filled in"
  // (a username of spaces counts as empty), and it works by disabling the
  // submit button, not through the schema. Pressing Enter in the password
  // field submits the form through that button, so a disabled button must
  // mean no request at all. Counted on the request log, since sending
  // nothing is the whole point.
  it("sends nothing while the username is blank, even on Enter", async () => {
    // Arrange
    const recorder = recordRequests();
    const { user } = renderWithProviders(<Login />, startAt);

    // Act
    await user.type(screen.getByLabelText("Username"), "   ");
    await user.type(
      screen.getByLabelText("Password"),
      "secret-password{Enter}",
    );

    // Assert
    expect(screen.getByRole("button", { name: "Log In" })).toBeDisabled();
    expect(recorder.calls).toEqual([]);
  });
});
