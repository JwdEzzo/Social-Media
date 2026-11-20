import { describe, expect, it } from "vitest";
import reducer, {
  closePostModal,
  openPostModal,
  saveModalScrollPosition,
} from "@/slices/viewPostSlice";

// Post 7 scrolled to 300, then the author was clicked (modal closed, state kept)
const leftForProfile = [
  openPostModal(7),
  saveModalScrollPosition(300),
  closePostModal({ preserveState: true }),
].reduce(reducer, reducer(undefined, { type: "init" }));

describe("viewPostSlice modal scroll position (B35)", () => {
  it("Back re-opens the same post and keeps its offset to restore", () => {
    expect(reducer(leftForProfile, openPostModal(7)).modalScrollPosition).toBe(
      300,
    );
  });

  it("opening a different post starts at the top", () => {
    expect(reducer(leftForProfile, openPostModal(8)).modalScrollPosition).toBe(
      0,
    );
  });

  it("a normal close forgets the offset", () => {
    const closed = reducer(leftForProfile, closePostModal());
    expect(reducer(closed, openPostModal(7)).modalScrollPosition).toBe(0);
  });
});
