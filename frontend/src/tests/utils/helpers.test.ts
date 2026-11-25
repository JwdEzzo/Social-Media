import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { formatCount, formatDate, formatTimeAgo } from "@/utils/helpers";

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

describe("formatTimeAgo", () => {
  // The clock is frozen so each row's distance from "now" is exact. Both now
  // and the timestamps have no offset, the way the backend's LocalDateTime
  // serialises ("2026-11-25T12:00:00"), so both parse as local time.
  beforeEach(() => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-11-25T12:00:00"));
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  // Each boundary on both sides: an off-by-one (<= for <) shows "60m ago"
  // instead of "1h ago", or "0m ago" for a brand new post.
  it.each([
    ["2026-11-25T12:00:00", "just now"],
    ["2026-11-25T11:59:01", "just now"], // 59 s
    ["2026-11-25T11:59:00", "1m ago"], // 60 s
    ["2026-11-25T11:00:01", "59m ago"], // 59 m 59 s
    ["2026-11-25T11:00:00", "1h ago"],
    ["2026-11-24T12:00:01", "23h ago"], // 23 h 59 m 59 s
    ["2026-11-24T12:00:00", "1d ago"],
    ["2026-10-26T12:00:00", "30d ago"], // no weeks or months: days keep counting
    ["2025-11-25T12:00:00", "365d ago"],
  ])("formats %s as %s", (timestamp, expected) => {
    expect(formatTimeAgo(timestamp)).toBe(expected);
  });

  // A server clock slightly ahead of the browser's gives a timestamp in the
  // future; it should read as new, not as "-1m ago".
  it("shows a timestamp in the future as just now", () => {
    expect(formatTimeAgo("2026-11-25T12:05:00")).toBe("just now");
  });

  // An unparseable date gives NaN; without the guard it would render "NaNd ago".
  it("returns an empty string for an unparseable date", () => {
    expect(formatTimeAgo("not a date")).toBe("");
    expect(formatTimeAgo("")).toBe("");
  });
});

describe("formatDate", () => {
  // The date part of the timestamp as sent, with no timezone conversion: a
  // Date round trip could shift a late-evening post to the next day.
  it("returns the calendar date of a timestamp", () => {
    expect(formatDate("2026-10-18T23:30:02")).toBe("2026-10-18");
    expect(formatDate("2026-10-18T13:03:02Z")).toBe("2026-10-18");
  });
});
