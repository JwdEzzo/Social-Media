import { useEffect, useRef } from "react";
import Spinner from "@/components/common/spinner";
import { ErrorState } from "@/components/common/status-card";

interface LoadMoreTriggerProps {
  hasNextPage: boolean;
  isFetchingNextPage: boolean;
  // The last load-more failed (usePagedList's isLoadMoreError)
  isError: boolean;
  onLoadMore: () => void;
}

// Infinite scroll for plain (non-Virtuoso) lists: place it after the last item.
// It renders an invisible sentinel and calls onLoadMore when it scrolls into view.
// Also works inside scroll containers (e.g. the comments in ViewPostModal), since the
// observer clips the sentinel by its overflow ancestors.
function LoadMoreTrigger({
  hasNextPage,
  isFetchingNextPage,
  isError,
  onLoadMore,
}: LoadMoreTriggerProps) {
  const sentinelRef = useRef<HTMLDivElement>(null);

  // Re-runs after every fetch, so if the new page still doesn't fill the screen
  // the sentinel is visible again and the next page loads straight away.
  // After a failure the sentinel is replaced by a Retry button: a fresh observer
  // fires at once while the sentinel is on screen, so keeping it would retry in a loop.
  useEffect(() => {
    const sentinel = sentinelRef.current;
    if (!sentinel || !hasNextPage || isFetchingNextPage || isError) return;

    const observer = new IntersectionObserver(
      ([entry]) => {
        if (entry.isIntersecting) onLoadMore();
      },
      { rootMargin: "200px" },
    );
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [hasNextPage, isFetchingNextPage, isError, onLoadMore]);

  if (isFetchingNextPage) {
    return (
      <div className="flex justify-center py-4">
        <Spinner className="size-5" />
      </div>
    );
  }

  if (!hasNextPage) return null;

  if (isError) {
    return (
      <ErrorState
        message="Couldn't load more"
        onRetry={onLoadMore}
        className="py-4"
      />
    );
  }

  return <div ref={sentinelRef} className="h-px" />;
}

export default LoadMoreTrigger;
