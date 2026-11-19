// Which screen the post modal shows. Pure so the order of checks is testable.

export type PostModalView = "error" | "loading" | "deleting" | "ready";

export interface PostModalViewInput {
  selectedPostId: number | null;
  // Id of the post the post query returned for selectedPostId (currentData)
  loadedPostId: number | undefined;
  isPostLoading: boolean;
  isCommentsLoading: boolean;
  isPostError: boolean;
  isCommentsError: boolean;
  isPostDeleting: boolean;
}

export function getPostModalView(input: PostModalViewInput): PostModalView {
  // Errors first: a failed post (404 deleted, 403 owner went private) never
  // produces a post for this id, so the ready check below would wait forever
  if (input.isPostError || input.isCommentsError) return "error";

  const isPostReady =
    input.loadedPostId === input.selectedPostId &&
    !input.isPostLoading &&
    !input.isCommentsLoading;

  if (!isPostReady || input.isPostDeleting) {
    return isPostReady ? "deleting" : "loading";
  }
  return "ready";
}
