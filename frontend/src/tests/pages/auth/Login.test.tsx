// @vitest-environment jsdom
import { afterEach, describe, expect, it } from "vitest";
import { screen } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import Login from "@/pages/auth/Login";
import { INVALID_CREDENTIALS_MESSAGE } from "@/utils/login-error";
import { aLoginResponse } from "@/tests/support/fixtures";
import { startAt } from "@/tests/support/location-probe";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// Where a login error goes is describeLoginError's call
// (login-error.test.ts); these check the form shows it there: a field error
// as its input's accessible description, the banner by its alert role.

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

  // The login throttle (429) isn't a wrong password: saying so would send
  // the user retyping a correct password into a lockout. It goes in the
  // banner (the next test pins its text).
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

  // The banner carries the server's own message ("try again in a minute" is
  // the useful part). Through the real endpoint, so it catches an error
  // shape that login-error.test.ts can only assume.
  it("a 429 shows the server's throttle message, not the generic fallback", async () => {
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

  // Extended: the only client-side check is "both filled in" (spaces count
  // as empty), done by disabling the submit button. Enter in the password
  // field submits through it, so no request may go out.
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
