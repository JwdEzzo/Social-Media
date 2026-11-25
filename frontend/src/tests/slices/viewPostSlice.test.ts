import { describe, expect, it } from "vitest";
import reducer, {
  closePostModal,
  openPostModal,
  saveHomePageScrollPosition,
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

describe("viewPostSlice open and close", () => {
  const initial = reducer(undefined, { type: "init" });

  // Nothing open on first load: a stale selectedPostId would open a modal
  // over the first page the user sees.
  it("starts closed, with no post and no saved offsets", () => {
    expect(initial).toEqual({
      isOpen: false,
      selectedPostId: null,
      modalScrollPosition: 0,
      homePageScrollPosition: 0,
    });
  });

  it("openPostModal opens the given post", () => {
    expect(reducer(initial, openPostModal(7))).toMatchObject({
      isOpen: true,
      selectedPostId: 7,
    });
  });

  // HomePage saves the feed's offset and *then* opens the post, in that
  // order (HomePage.tsx), and restores the offset when Back from a profile
  // re-opens the modal. If openPostModal reset it, Back would land at the
  // top of the feed.
  it("openPostModal keeps the feed offset saved just before it", () => {
    const saved = reducer(initial, saveHomePageScrollPosition(1200));

    expect(reducer(saved, openPostModal(7)).homePageScrollPosition).toBe(1200);
  });

  // A normal close ends this viewing: both offsets belong to it, so a later
  // open of any post must not restore them.
  it("a normal close clears the post and both offsets", () => {
    const viewing = [
      openPostModal(7),
      saveModalScrollPosition(300),
      saveHomePageScrollPosition(1200),
    ].reduce(reducer, initial);

    expect(reducer(viewing, closePostModal())).toEqual(initial);
  });

  // Leaving for a profile keeps the post and the feed offset, so Back can
  // re-open the post over the feed where it was. (The modal offset on Back:
  // the B35 tests above.)
  it("a close with preserveState keeps the post and the feed offset", () => {
    const viewing = [openPostModal(7), saveHomePageScrollPosition(1200)].reduce(
      reducer,
      initial,
    );

    expect(
      reducer(viewing, closePostModal({ preserveState: true })),
    ).toMatchObject({
      isOpen: false,
      selectedPostId: 7,
      homePageScrollPosition: 1200,
    });
  });
});
