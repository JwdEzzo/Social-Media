import { describe, expect, it } from "vitest";
import {
  getPostModalView,
  type PostModalViewInput,
} from "@/components/posts/post-modal-view";

const loaded: PostModalViewInput = {
  selectedPostId: 5,
  loadedPostId: 5,
  isPostLoading: false,
  isCommentsLoading: false,
  isPostError: false,
  isCommentsError: false,
  isPostDeleting: false,
};

describe("getPostModalView", () => {
  // B6: a 404/403 leaves no post for this id, so a "ready" check that runs
  // first shows "Loading post..." forever
  it("shows the error when the post fails to load", () => {
    expect(
      getPostModalView({ ...loaded, loadedPostId: undefined, isPostError: true }),
    ).toBe("error");
  });

  it("shows the error when the comments fail to load", () => {
    expect(
      getPostModalView({ ...loaded, isCommentsLoading: false, isCommentsError: true }),
    ).toBe("error");
  });

  it("shows the error when the comments failed before the post arrived", () => {
    expect(
      getPostModalView({ ...loaded, loadedPostId: undefined, isCommentsError: true }),
    ).toBe("error");
  });

  it("is loading while the post for this id hasn't arrived", () => {
    expect(getPostModalView({ ...loaded, loadedPostId: undefined, isPostLoading: true })).toBe(
      "loading",
    );
  });

  it("is loading while the comments load", () => {
    expect(getPostModalView({ ...loaded, isCommentsLoading: true })).toBe("loading");
  });

  it("shows deleting while the delete runs", () => {
    expect(getPostModalView({ ...loaded, isPostDeleting: true })).toBe("deleting");
  });

  it("is ready once post and comments are in", () => {
    expect(getPostModalView(loaded)).toBe("ready");
  });
});
