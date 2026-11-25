import { describe, expect, it, vi } from "vitest";
import type { UseFormReturn } from "react-hook-form";
import { applyServerErrors, getErrorMessage } from "@/utils/errors";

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

describe("applyServerErrors", () => {
  // applyServerErrors only ever calls form.setError, so a form that records
  // those calls shows exactly where each message landed, without rendering a
  // real form.
  type SignUpForm = { username: string; email: string; password: string };
  function aForm() {
    const setError = vi.fn();
    return {
      setError,
      form: { setError } as unknown as UseFormReturn<SignUpForm>,
    };
  }
  const fields = ["username", "email", "password"] as const;

  // The sign-up 409: each conflict must show under its own input. A mix-up
  // here puts "username taken" under the email field.
  it("puts each server field error on the matching form field", () => {
    const { setError, form } = aForm();

    applyServerErrors(
      {
        status: 409,
        message: "Registration conflict",
        fieldErrors: {
          email: ["An account with that email already exists."],
          username: ["That username is taken."],
        },
      },
      form,
      fields,
    );

    expect(setError.mock.calls).toEqual([
      ["email", { message: "An account with that email already exists." }],
      ["username", { message: "That username is taken." }],
    ]);
  });

  // A field can fail several constraints at once; all of them must show, not
  // just the first.
  it("joins several messages for one field with a space", () => {
    const { setError, form } = aForm();

    applyServerErrors(
      {
        status: 400,
        message: "Invalid",
        fieldErrors: { password: ["Too short.", "Needs a digit."] },
      },
      form,
      fields,
    );

    expect(setError).toHaveBeenCalledWith("password", {
      message: "Too short. Needs a digit.",
    });
    expect(setError).toHaveBeenCalledTimes(1);
  });

  // A key the form doesn't register (`_form`, or a field the backend renamed)
  // has no input to show under. It must still reach the user, on the banner,
  // rather than be dropped or throw.
  it("puts errors for fields the form doesn't have on the banner, next to the field errors", () => {
    const { setError, form } = aForm();

    applyServerErrors(
      {
        status: 409,
        message: "Registration conflict",
        fieldErrors: {
          _form: ["Registration is closed."],
          phone: ["Phone is invalid."],
          email: ["Email is taken."],
        },
      },
      form,
      fields,
    );

    expect(setError.mock.calls).toEqual([
      ["email", { message: "Email is taken." }],
      ["root.server", { message: "Registration is closed. Phone is invalid." }],
    ]);
  });

  // A 500 or the server being down carries no field errors: without the
  // banner, the submit would fail with nothing on screen.
  it("puts the message on the banner when there are no field errors", () => {
    const { setError, form } = aForm();

    applyServerErrors(
      {
        status: "FETCH_ERROR",
        message: "Cannot connect to server. Please try again later.",
        fieldErrors: {},
      },
      form,
      fields,
    );

    expect(setError.mock.calls).toEqual([
      [
        "root.server",
        { message: "Cannot connect to server. Please try again later." },
      ],
    ]);
  });

  // A rejection that isn't an ApiError and has no message of its own (RTK's
  // SerializedError can lack one) has neither key; the banner still says
  // something instead of staying empty.
  it("falls back to a generic banner for an error with no message or field errors", () => {
    const { setError, form } = aForm();

    applyServerErrors({ name: "AbortError" }, form, fields);

    expect(setError.mock.calls).toEqual([
      ["root.server", { message: "Something went wrong." }],
    ]);
  });
});
