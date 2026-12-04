// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from "vitest";
import { screen } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import SignUp from "@/pages/auth/SignUp";
import { aLoginResponse, aUser } from "@/tests/support/fixtures";
import { startAt } from "@/tests/support/location-probe";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// Sign-up, then an automatic login. Where errors go is applyServerErrors'
// job (errors.test.ts); these check the wiring: field errors as input
// descriptions, anything else in the alert banner.

afterEach(() => {
  localStorage.clear();
  vi.restoreAllMocks();
});

function serveSignUp(response: () => Response) {
  server.use(
    http.post(api("/users/sign-up"), response),
    http.post(api("/users/login"), () => HttpResponse.json(aLoginResponse())),
  );
}

async function fillIn(
  user: ReturnType<typeof renderWithProviders>["user"],
  {
    email = "alice001@example.com",
    username = "alice001",
    password = "secret-pw",
  } = {},
) {
  await user.type(screen.getByLabelText("Email"), email);
  await user.type(screen.getByLabelText("Username"), username);
  await user.type(screen.getByLabelText("Password"), password);
}

describe("SignUp", () => {
  // Extended: only the server knows a username or email is taken. Its 400
  // lists errors per field; each lands under its input, and no login is
  // tried. SignUp logs the error: silenced here.
  it("puts the server's field errors under the matching inputs and doesn't log in", async () => {
    // Arrange
    vi.spyOn(console, "error").mockImplementation(() => {});
    serveSignUp(() =>
      HttpResponse.json(
        {
          message: "Validation failed",
          errors: {
            username: ["Username is already taken."],
            email: ["Email is already in use."],
          },
        },
        { status: 400 },
      ),
    );
    const recorder = recordRequests();
    const { user } = renderWithProviders(<SignUp />, startAt);
    await fillIn(user);

    // Act
    await user.click(screen.getByRole("button", { name: "Create Account" }));

    // Assert
    expect(
      await screen.findByText("Username is already taken."),
    ).toBeInTheDocument();
    expect(screen.getByLabelText("Username")).toHaveAccessibleDescription(
      "Username is already taken.",
    );
    expect(screen.getByLabelText("Email")).toHaveAccessibleDescription(
      "Email is already in use.",
    );
    expect(screen.queryByRole("alert")).toBeNull();
    expect(recorder.calls).toEqual(["POST /users/sign-up"]);
  });

  // An error that names no field (a 409, a 500) has nowhere to go but the
  // banner; dropping it would leave the user with a form that did nothing.
  it("shows an error without field errors in the banner", async () => {
    // Arrange
    vi.spyOn(console, "error").mockImplementation(() => {});
    serveSignUp(() =>
      HttpResponse.json(
        { message: "Sign-ups are closed right now." },
        { status: 409 },
      ),
    );
    const { user } = renderWithProviders(<SignUp />, startAt);
    await fillIn(user);

    // Act
    await user.click(screen.getByRole("button", { name: "Create Account" }));

    // Assert
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Sign-ups are closed right now.",
    );
  });

  // Success signs the new user in with the same credentials (sign-up
  // first: logging in before the account exists is a 401), stores the
  // token, and opens the set-profile step.
  it("creates the account, logs in with the same credentials, and opens set-profile", async () => {
    // Arrange
    serveSignUp(() =>
      HttpResponse.json(aUser({ username: "alice001" }), { status: 201 }),
    );
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(<SignUp />, startAt);
    await fillIn(user);

    // Act
    await user.click(screen.getByRole("button", { name: "Create Account" }));

    // Assert
    expect(await screen.findByText("at /me/set-profile")).toBeInTheDocument();
    expect(store.getState().auth.token).toBe("jwt-alice");
    expect(localStorage.getItem("token")).toBe("jwt-alice");
    await recorder.settled();
    expect(recorder.requests.map((r) => [r.method, r.path, r.body])).toEqual([
      [
        "POST",
        "/users/sign-up",
        {
          email: "alice001@example.com",
          username: "alice001",
          password: "secret-pw",
        },
      ],
      ["POST", "/users/login", { username: "alice001", password: "secret-pw" }],
    ]);
  });

  // Extended: each field's rule shows its message once the field is left,
  // and submit stays disabled while any is invalid. Enter in the last field
  // submits through it, so nothing may be sent.
  it("shows the client-side rule messages and sends nothing while the form is invalid", async () => {
    // Arrange
    const recorder = recordRequests();
    const { user } = renderWithProviders(<SignUp />, startAt);

    // Act
    await fillIn(user, {
      email: "not-an-email",
      username: "bob",
      password: "short{Enter}",
    });
    await user.tab();

    // Assert
    expect(screen.getByLabelText("Email")).toHaveAccessibleDescription(
      "Email is not valid.",
    );
    expect(screen.getByLabelText("Username")).toHaveAccessibleDescription(
      "Username must be between 8 and 20 characters.",
    );
    expect(screen.getByLabelText("Password")).toHaveAccessibleDescription(
      "Password must be between 8 and 20 characters.",
    );
    expect(
      screen.getByRole("button", { name: "Create Account" }),
    ).toBeDisabled();
    expect(recorder.calls).toEqual([]);
  });
});
