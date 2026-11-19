import { createSlice, type PayloadAction } from "@reduxjs/toolkit";
import { closePostModal, openPostModal } from "@/slices/viewPostSlice";

interface ReplyModeState {
  isReplying: boolean;
  commentId: number | null;
  username: string | null;
}

const ReplyModeInitialState: ReplyModeState = {
  isReplying: false,
  commentId: null,
  username: null,
};

export const replyModeSlice = createSlice({
  name: "replyMode",
  initialState: ReplyModeInitialState,
  reducers: {
    enterReplyMode: (
      state,
      action: PayloadAction<{ commentId: number; username: string }>,
    ) => {
      state.isReplying = true;
      state.commentId = action.payload.commentId;
      state.username = action.payload.username;
    },
    closeReplyMode: (state) => {
      state.isReplying = false;
      state.commentId = null;
    },
    resetReplyMode: () => ReplyModeInitialState,
  },
  // Reply mode belongs to one viewing of one post: opening or closing the post
  // modal by any route ends it, so a reply can't land on the previous post
  extraReducers: (builder) => {
    builder
      .addCase(openPostModal, () => ReplyModeInitialState)
      .addCase(closePostModal, () => ReplyModeInitialState);
  },
});

export const { enterReplyMode, closeReplyMode, resetReplyMode } =
  replyModeSlice.actions;

export default replyModeSlice.reducer;
