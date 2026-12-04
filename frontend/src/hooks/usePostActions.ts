import { useTogglePostLikeMutation } from "@/api/posts/postLikesApi";
import { useTogglePostSaveMutation } from "@/api/posts/postSavesApi";
import { toastOnError } from "@/utils/toast-on-error";

/**
 * Like / save toggles for a post. Called in the card that renders the buttons, so
 * each card gets its own isToggling state and pages pass no handlers down. The
 * mutations' invalidatesTags refresh the counts and the liked / saved tabs.
 */
export function usePostActions() {
  const [togglePostLike, { isLoading: isTogglingPostLike }] =
    useTogglePostLikeMutation();
  const [togglePostSave, { isLoading: isTogglingSavePost }] =
    useTogglePostSaveMutation();

  async function handleTogglePostLike(postId: number) {
    // Ignore clicks while the previous toggle is still in flight
    if (isTogglingPostLike) return;
    await toastOnError(
      togglePostLike(postId).unwrap(),
      "Couldn't update your like.",
    );
  }

  async function handleToggleSavePost(postId: number) {
    if (isTogglingSavePost) return;
    await toastOnError(
      togglePostSave(postId).unwrap(),
      "Couldn't update your saved posts.",
    );
  }

  return {
    handleTogglePostLike,
    isTogglingPostLike,
    handleToggleSavePost,
    isTogglingSavePost,
  };
}
