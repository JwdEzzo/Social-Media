import { describe, expect, it } from "vitest";
import { formatCount } from "@/utils/helpers";

describe("formatCount", () => {
  it("shows a real zero as 0", () => {
    expect(formatCount(0)).toBe("0");
  });

  it("shows a loaded count as the number", () => {
    expect(formatCount(42)).toBe("42");
  });

  // undefined = still loading or the request failed; 0 would be a made-up value
  it("shows a dash when the count is unknown", () => {
    expect(formatCount(undefined)).toBe("–");
  });
});
