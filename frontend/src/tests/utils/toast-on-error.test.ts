import { beforeEach, describe, expect, it, vi } from "vitest";

vi.mock("sonner", () => ({ toast: { error: vi.fn() } }));

import { toast } from "sonner";
import { toastOnError } from "@/utils/toast-on-error";

describe("toastOnError", () => {
  beforeEach(() => vi.mocked(toast.error).mockClear());

  it("returns true and shows nothing when the request succeeds", async () => {
    await expect(toastOnError(Promise.resolve("ok"), "Nope")).resolves.toBe(
      true,
    );
    expect(toast.error).not.toHaveBeenCalled();
  });

  it("returns false and toasts the title plus the server's message", async () => {
    const error = { status: 404, message: "Request not found.", fieldErrors: {} };
    await expect(
      toastOnError(Promise.reject(error), "Couldn't accept the request."),
    ).resolves.toBe(false);
    expect(toast.error).toHaveBeenCalledWith("Couldn't accept the request.", {
      description: "Request not found.",
    });
  });

  it("never rethrows, so a click handler can't leave an unhandled rejection", async () => {
    await expect(
      toastOnError(Promise.reject(new Error("x")), "Failed."),
    ).resolves.toBe(false);
  });
});
