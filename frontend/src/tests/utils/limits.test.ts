import { describe, expect, it } from "vitest";
import { MAX_IMAGE_BYTES, isImageTooLarge } from "@/utils/limits";

describe("isImageTooLarge", () => {
  it("uses Spring's binary megabytes, like max-file-size=5MB", () => {
    expect(MAX_IMAGE_BYTES).toBe(5_242_880);
  });

  it("accepts a file exactly at the limit, as the server does", () => {
    expect(isImageTooLarge({ size: MAX_IMAGE_BYTES })).toBe(false);
  });

  it("rejects a file one byte over the limit", () => {
    expect(isImageTooLarge({ size: MAX_IMAGE_BYTES + 1 })).toBe(true);
  });
});
