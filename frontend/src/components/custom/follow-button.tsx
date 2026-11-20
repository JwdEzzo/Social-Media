import {
  useCancelFollowRequestMutation,
  useHasPendingRequestQuery,
  useIsFollowedQuery,
  useToggleFollowMutation,
} from "@/api/followers/followApi";
import {
  getFollowButtonState,
  type FollowButtonVariant,
} from "@/components/custom/follow-button-state";
import { Button } from "@/components/ui/button";
import { toastOnError } from "@/utils/toast-on-error";
import { useState } from "react";

interface FollowButtonProps {
  username: string;
}

const variantClasses: Record<FollowButtonVariant, string> = {
  cancel: "bg-destructive text-white hover:bg-destructive/90",
  pending: "bg-secondary text-secondary-foreground hover:bg-secondary/80",
  following:
    "bg-secondary text-secondary-foreground hover:bg-destructive/10 hover:text-destructive",
  follow: "bg-sky-500 text-white hover:bg-sky-600",
  neutral: "bg-secondary text-secondary-foreground",
};

// toggleFollow's invalidatesTags refreshes everything a follow affects
// (counts, follower lists, the following feed), so no callback is needed here
function FollowButton({ username }: FollowButtonProps) {
  const [isHoveringPending, setIsHoveringPending] = useState(false);

  // currentData, not data: data keeps the previous username's answer while
  // this one loads, which would show another profile's Follow/Unfollow state
  const followedQuery = useIsFollowedQuery(username);
  const pendingQuery = useHasPendingRequestQuery(username);
  const [toggleFollow, { isLoading: isTogglingFollow }] =
    useToggleFollowMutation();
  const [cancelRequest, { isLoading: isCancelling }] =
    useCancelFollowRequestMutation();

  const pendingRequestId = pendingQuery.currentData;
  const state = getFollowButtonState({
    isFollowed: followedQuery.currentData,
    pendingRequestId,
    isStatusError: followedQuery.isError || pendingQuery.isError,
    isStatusFetching: followedQuery.isFetching || pendingQuery.isFetching,
    isMutating: isTogglingFollow || isCancelling,
    isHoveringPending,
  });

  // state.disabled already covers isMutating, so a second click can't fire
  function handleFollowClick() {
    if (state.action === "cancel" && pendingRequestId) {
      void toastOnError(
        cancelRequest({
          requestId: pendingRequestId,
          targetUsername: username,
        }).unwrap(),
        "Couldn't cancel the follow request.",
      );
    } else if (state.action === "toggle") {
      void toastOnError(
        toggleFollow(username).unwrap(),
        `Couldn't update your follow of ${username}.`,
      );
    }
  }

  return (
    <Button
      className={`ml-2 h-8 cursor-pointer rounded-lg px-4 text-sm font-semibold shadow-none transition-colors ${variantClasses[state.variant]}`}
      onClick={handleFollowClick}
      onMouseEnter={() => state.action === "cancel" && setIsHoveringPending(true)}
      onMouseLeave={() => setIsHoveringPending(false)}
      disabled={state.disabled}
    >
      {state.label}
    </Button>
  );
}

export default FollowButton;
