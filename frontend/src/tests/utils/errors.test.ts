import { describe, expect, it } from "vitest";
import { getErrorMessage } from "@/utils/errors";

describe("getErrorMessage", () => {
  it("returns the backend's message from a normalized ApiError", () => {
    const error = {
      status: 403,
      message: "You do not have permission to delete this post.",
      fieldErrors: {},
    };
    expect(getErrorMessage(error)).toBe(
      "You do not have permission to delete this post.",
    );
  });

  it("returns the connection message when the server is down", () => {
    const error = {
      status: "FETCH_ERROR",
      message: "Cannot connect to server. Please try again later.",
      fieldErrors: {},
    };
    expect(getErrorMessage(error)).toBe(
      "Cannot connect to server. Please try again later.",
    );
  });

  it("falls back when there is no usable message", () => {
    expect(getErrorMessage(undefined)).toBe("Something went wrong.");
    expect(getErrorMessage(null)).toBe("Something went wrong.");
    expect(getErrorMessage("boom")).toBe("Something went wrong.");
    expect(getErrorMessage({ status: 500 })).toBe("Something went wrong.");
    expect(getErrorMessage({ message: "   " })).toBe("Something went wrong.");
    expect(getErrorMessage({ message: 42 })).toBe("Something went wrong.");
  });

  it("uses a caller-supplied fallback", () => {
    expect(getErrorMessage({}, "Try again.")).toBe("Try again.");
  });
});
