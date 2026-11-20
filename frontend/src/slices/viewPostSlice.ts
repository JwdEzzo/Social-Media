import { createSlice, type PayloadAction } from "@reduxjs/toolkit";

interface ViewPostModalState {
  isOpen: boolean;
  selectedPostId: number | null;
  modalScrollPosition: number; // Modal scroll
  homePageScrollPosition: number; // HomePage scroll
}

const ViewPostModalInitialState: ViewPostModalState = {
  isOpen: false,
  selectedPostId: null,
  modalScrollPosition: 0,
  homePageScrollPosition: 0,
};

export const viewPostModalSlice = createSlice({
  name: "viewPostModal",
  initialState: ViewPostModalInitialState,
  reducers: {
    openPostModal: (state, action: PayloadAction<number>) => {
      // A saved offset belongs to the post it was saved on: only Back from a
      // profile re-opens that same post, and only then is it restored
      if (action.payload !== state.selectedPostId) {
        state.modalScrollPosition = 0;
      }
      state.isOpen = true;
      state.selectedPostId = action.payload;
    },
    closePostModal: (
      state,
      action: PayloadAction<{ preserveState?: boolean } | undefined>,
    ) => {
      state.isOpen = false;
      if (!action.payload?.preserveState) {
        state.selectedPostId = null;
        state.modalScrollPosition = 0;
        state.homePageScrollPosition = 0;
      }
    },
    saveModalScrollPosition: (state, action: PayloadAction<number>) => {
      state.modalScrollPosition = action.payload;
    },
    saveHomePageScrollPosition: (state, action: PayloadAction<number>) => {
      state.homePageScrollPosition = action.payload;
    },
  },
});

export const {
  openPostModal,
  closePostModal,
  saveModalScrollPosition,
  saveHomePageScrollPosition,
} = viewPostModalSlice.actions;

export default viewPostModalSlice.reducer;
