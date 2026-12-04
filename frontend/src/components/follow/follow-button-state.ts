// What the Follow button shows and does, decided from the follow-status queries.
// Kept as a pure function so the rules can be unit tested without rendering.

export interface FollowButtonInput {
  // useIsFollowedQuery result for this username (undefined = not known)
  isFollowed: boolean | undefined;
  // useHasPendingRequestQuery result: request id, 0 when none (undefined = not known)
  pendingRequestId: number | undefined;
  // Either status query failed
  isStatusError: boolean;
  // Either status query is (re)fetching
  isStatusFetching: boolean;
  // A follow/unfollow/cancel mutation is running
  isMutating: boolean;
  isHoveringPending: boolean;
}

export type FollowButtonVariant =
  | "follow"
  | "following"
  | "pending"
  | "cancel"
  | "neutral";

export interface FollowButtonState {
  label: string;
  variant: FollowButtonVariant;
  // What a click does
  action: "toggle" | "cancel" | "none";
  disabled: boolean;
}

export function getFollowButtonState(input: FollowButtonInput): FollowButtonState {
  const { isFollowed, pendingRequestId, isHoveringPending, isMutating } = input;

  // The backend endpoint is a toggle: a click unfollows if a follow exists,
  // whatever the label said. So only allow clicks once both statuses are
  // known and fresh, or "Follow" on a slow/failed load can unfollow someone.
  if (input.isStatusError) {
    return { label: "Unavailable", variant: "neutral", action: "none", disabled: true };
  }
  if (isFollowed === undefined || pendingRequestId === undefined) {
    return { label: "…", variant: "neutral", action: "none", disabled: true };
  }
  // Known but refetching (e.g. right after a click): keep the label, block
  // clicks until the fresh status lands
  const disabled = isMutating || input.isStatusFetching;

  if (pendingRequestId > 0) {
    return {
      label: isHoveringPending ? "Cancel" : "Pending",
      variant: isHoveringPending ? "cancel" : "pending",
      action: "cancel",
      disabled,
    };
  }
  if (isFollowed) {
    return { label: "Unfollow", variant: "following", action: "toggle", disabled };
  }
  return { label: "Follow", variant: "follow", action: "toggle", disabled };
}
