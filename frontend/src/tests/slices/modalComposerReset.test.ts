import { describe, expect, it } from "vitest";
import replyModeReducer, {
  closeReplyMode,
  enterReplyMode,
  resetReplyMode,
} from "@/slices/replyModeSlice";
import editModeReducer, {
  closeEditMode,
  enterEditCommentMode,
  enterEditReplyMode,
} from "@/slices/editModeSlice";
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
      replyModeReducer(replying, closePostModal({ preserveState: true }))
        .commentId,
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

describe("replyModeSlice reducers", () => {
  const replying = replyModeReducer(
    undefined,
    enterReplyMode({ commentId: 42, username: "alice" }),
  );

  // The composer shows "Replying to @alice" and posts under comment 42.
  it("enterReplyMode records the comment and who is being replied to", () => {
    expect(replying).toEqual({
      isReplying: true,
      commentId: 42,
      username: "alice",
    });
  });

  // What ViewPostModal dispatches after a reply is sent or cancelled: a
  // leftover commentId would make the next plain comment a reply.
  it("resetReplyMode returns to no reply at all", () => {
    expect(replyModeReducer(replying, resetReplyMode())).toEqual({
      isReplying: false,
      commentId: null,
      username: null,
    });
  });

  // Pinned as it is: closeReplyMode leaves the username behind. Nothing
  // dispatches it today (ViewPostModal uses resetReplyMode), and the
  // username is only meaningful while isReplying is true.
  it("closeReplyMode ends the reply but keeps the username", () => {
    expect(replyModeReducer(replying, closeReplyMode())).toEqual({
      isReplying: false,
      commentId: null,
      username: "alice",
    });
  });
});

describe("editModeSlice reducers", () => {
  // Editing a comment and editing a reply are exclusive: the save handler
  // picks the endpoint from editType, and a leftover id from the other kind
  // would edit the wrong thing.
  it("enterEditCommentMode edits a comment", () => {
    expect(editModeReducer(undefined, enterEditCommentMode(42))).toEqual({
      isEditing: true,
      commentId: 42,
      replyId: null,
      editType: "comment",
    });
  });

  it("enterEditReplyMode while editing a comment switches to the reply", () => {
    const editingComment = editModeReducer(undefined, enterEditCommentMode(42));

    expect(editModeReducer(editingComment, enterEditReplyMode(7))).toEqual({
      isEditing: true,
      commentId: null,
      replyId: 7,
      editType: "reply",
    });
  });

  it("enterEditCommentMode while editing a reply switches to the comment", () => {
    const editingReply = editModeReducer(undefined, enterEditReplyMode(7));

    expect(editModeReducer(editingReply, enterEditCommentMode(42))).toEqual({
      isEditing: true,
      commentId: 42,
      replyId: null,
      editType: "comment",
    });
  });

  it("closeEditMode clears the edit", () => {
    const editingReply = editModeReducer(undefined, enterEditReplyMode(7));

    expect(editModeReducer(editingReply, closeEditMode())).toEqual({
      isEditing: false,
      commentId: null,
      replyId: null,
      editType: null,
    });
  });
});
