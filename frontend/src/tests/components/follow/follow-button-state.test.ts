import { describe, expect, it } from "vitest";
import {
  getFollowButtonState,
  type FollowButtonInput,
} from "@/components/follow/follow-button-state";

// Settled, idle defaults: status known (not following, no request), nothing running
const known: FollowButtonInput = {
  isFollowed: false,
  pendingRequestId: 0,
  isStatusError: false,
  isStatusFetching: false,
  isMutating: false,
  isHoveringPending: false,
};

describe("getFollowButtonState", () => {
  // B7: the backend endpoint is a toggle, so a click while the status is unknown
  // can unfollow someone the button claimed you weren't following.
  it("is not clickable while the follow status is still loading", () => {
    const s = getFollowButtonState({
      ...known,
      isFollowed: undefined,
      pendingRequestId: undefined,
      isStatusFetching: true,
    });
    expect(s.disabled).toBe(true);
    expect(s.action).toBe("none");
    expect(s.label).not.toBe("Follow");
  });

  it("is not clickable when the follow status failed to load", () => {
    const s = getFollowButtonState({
      ...known,
      isFollowed: undefined,
      pendingRequestId: undefined,
      isStatusError: true,
    });
    expect(s.action).toBe("none");
    expect(s.label).not.toBe("Follow");
  });

  it("is not clickable while only the pending-request status is unknown", () => {
    const s = getFollowButtonState({ ...known, pendingRequestId: undefined });
    expect(s.disabled).toBe(true);
    expect(s.action).toBe("none");
  });

  it("is not clickable while the status refetches after a toggle", () => {
    // Old value still cached, so the label is stale until the refetch lands
    const s = getFollowButtonState({ ...known, isFollowed: true, isStatusFetching: true });
    expect(s.disabled).toBe(true);
  });

  it("offers Follow when known not to follow", () => {
    const s = getFollowButtonState(known);
    expect(s).toMatchObject({ label: "Follow", action: "toggle", disabled: false });
  });

  it("offers Unfollow when known to follow", () => {
    const s = getFollowButtonState({ ...known, isFollowed: true });
    expect(s).toMatchObject({ label: "Unfollow", action: "toggle", disabled: false });
  });

  it("offers Pending/Cancel when a request is pending", () => {
    expect(getFollowButtonState({ ...known, pendingRequestId: 7 })).toMatchObject({
      label: "Pending",
      action: "cancel",
    });
    expect(
      getFollowButtonState({ ...known, pendingRequestId: 7, isHoveringPending: true }),
    ).toMatchObject({ label: "Cancel", action: "cancel" });
  });

  it("is disabled while a mutation runs", () => {
    expect(getFollowButtonState({ ...known, isMutating: true }).disabled).toBe(true);
  });
});
