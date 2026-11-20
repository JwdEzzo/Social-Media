import { describe, expect, it } from "vitest";
import replyModeReducer, { enterReplyMode } from "@/slices/replyModeSlice";
import editModeReducer, { enterEditCommentMode } from "@/slices/editModeSlice";
import { closePostModal, openPostModal } from "@/slices/viewPostSlice";

// B8: reply/edit mode belongs to one viewing of one post. If it survives the
// modal closing, a reply typed on post B lands on post A's comment.
describe("reply/edit mode resets with the post modal", () => {
  const replying = replyModeReducer(
    undefined,
    enterReplyMode({ commentId: 42, username: "alice" }),
  );
  const editing = editModeReducer(undefined, enterEditCommentMode(42));

  it("clears reply mode when the modal closes", () => {
    expect(replyModeReducer(replying, closePostModal()).isReplying).toBe(false);
    expect(
      replyModeReducer(replying, closePostModal({ preserveState: true })).commentId,
    ).toBeNull();
  });

  it("clears reply mode when another post opens", () => {
    expect(replyModeReducer(replying, openPostModal(7)).isReplying).toBe(false);
  });

  it("clears edit mode when the modal closes or another post opens", () => {
    expect(editModeReducer(editing, closePostModal()).isEditing).toBe(false);
    expect(editModeReducer(editing, openPostModal(7)).commentId).toBeNull();
  });
});
