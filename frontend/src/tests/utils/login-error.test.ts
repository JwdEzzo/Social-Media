import { describe, expect, it } from "vitest";
import {
  describeLoginError,
  INVALID_CREDENTIALS_MESSAGE,
} from "@/utils/login-error";

// Errors as toApiError normalizes them (ApiError: status + message). authApi's
// base query does that too since B56 (authApi.test.ts pins it).
describe("describeLoginError (B31)", () => {
  it("a 401 is a wrong username or password, shown under the password", () => {
    expect(
      describeLoginError({
        status: 401,
        message: "The credentials provided are not valid.",
      }),
    ).toEqual({ target: "password", message: INVALID_CREDENTIALS_MESSAGE });
  });

  it("a 429 shows the server's throttle message in the banner", () => {
    expect(
      describeLoginError({
        status: 429,
        message: "Too many failed login attempts. Please try again later.",
      }),
    ).toEqual({
      target: "root.server",
      message: "Too many failed login attempts. Please try again later.",
    });
  });

  it("a backend that is down doesn't blame the password", () => {
    expect(
      describeLoginError({
        status: "FETCH_ERROR",
        message: "Cannot connect to server. Please try again later.",
      }),
    ).toEqual({
      target: "root.server",
      message: "Cannot connect to server. Please try again later.",
    });
  });

  it("a 500 without a message falls back to a generic banner", () => {
    expect(describeLoginError({ status: 500, message: "" })).toEqual({
      target: "root.server",
      message: "Couldn't log in. Please try again.",
    });
  });
});
