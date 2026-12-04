import {
  useCancelFollowRequestMutation,
  useGetAllOutgoingFollowRequestsInfiniteQuery,
} from "@/api/followers/followApi";
import { Button } from "@/components/ui/button";
import { usePagedList } from "@/hooks/usePagedList";
import { usePendingIds } from "@/hooks/usePendingIds";
import { toastOnError } from "@/utils/toast-on-error";
import RequestListCard from "@/components/follow/request-list-card";
import UserRow from "@/components/common/user-row";

function CancellingRequestsCard() {
  const {
    items: outgoingRequests,
    loadMore,
    hasNextPage,
    isFetchingNextPage,
  } = usePagedList(useGetAllOutgoingFollowRequestsInfiniteQuery(), "requestId");

  const [cancelFollowRequest] = useCancelFollowRequestMutation();
  const { run, isPending } = usePendingIds<number>();

  function handleCancel(requestId: number, targetUsername: string) {
    void run(requestId, () =>
      toastOnError(
        cancelFollowRequest({ requestId, targetUsername }).unwrap(),
        `Couldn't cancel your request to ${targetUsername}.`,
      ),
    );
  }

  if (outgoingRequests.length === 0) {
    return null;
  }

  return (
    <RequestListCard
      title="Outgoing Requests"
      hasNextPage={hasNextPage}
      isFetchingNextPage={isFetchingNextPage}
      onLoadMore={loadMore}
    >
      {outgoingRequests.map((request) => (
        <UserRow
          key={request.requestId}
          className="border-b border-border py-2"
          username={request.targetUsername}
          profilePictureUrl={request.targetProfilePictureUrl}
          action={
            // Cancel Request Button: turns red on hover
            <Button
              className="h-8 rounded-lg bg-secondary px-4 text-sm font-semibold text-secondary-foreground shadow-none hover:bg-destructive hover:text-white"
              disabled={isPending(request.requestId)}
              onClick={() =>
                handleCancel(request.requestId, request.targetUsername)
              }
            >
              Cancel
            </Button>
          }
        />
      ))}
    </RequestListCard>
  );
}

export default CancellingRequestsCard;
