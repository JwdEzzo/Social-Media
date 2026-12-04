import type { GetPostResponse } from "@/types/response-types";
import { Virtuoso } from "react-virtuoso";
import HomePagePostCard from "@/components/posts/HomePagePostCard";
import Spinner from "@/components/common/spinner";
import { ErrorState } from "@/components/common/status-card";

interface RenderedPostsProps {
  posts: GetPostResponse[];
  onViewComments: (postId: number) => void;
  // Infinite scroll: called when the last post is rendered, e.g. to fetch the next page
  onEndReached?: () => void;
  isFetchingMore?: boolean;
  // The last load-more failed: the footer shows a retry that calls onEndReached
  // (Virtuoso won't call endReached again until the post count changes)
  isLoadMoreError?: boolean;
}

interface FooterContext {
  isFetchingMore?: boolean;
  isLoadMoreError?: boolean;
  onRetry?: () => void;
}

// Defined outside the component so Virtuoso doesn't remount it on every render;
// it reads its state through Virtuoso's context prop instead of a closure.
function Footer({ context }: { context?: FooterContext }) {
  if (context?.isFetchingMore) {
    return (
      <div className="flex justify-center py-6">
        <Spinner />
      </div>
    );
  }
  if (context?.isLoadMoreError && context.onRetry) {
    return (
      <ErrorState
        message="Couldn't load more posts"
        onRetry={context.onRetry}
        className="py-6"
      />
    );
  }
  return null;
}

//  We pass the props of the HomePagePostCard component to the RenderedPosts Component which then passes them to the HomePagePostCard component in the virtuoso component
function RenderedPosts({
  posts,
  onViewComments,
  onEndReached,
  isFetchingMore,
  isLoadMoreError,
}: RenderedPostsProps) {
  return (
    <div className="!h-full !w-full">
      <Virtuoso<GetPostResponse, FooterContext>
        useWindowScroll
        data={posts}
        endReached={onEndReached}
        context={{ isFetchingMore, isLoadMoreError, onRetry: onEndReached }}
        components={{ Footer }}
        itemContent={(index) => {
          const post = posts[index];
          return (
            <div className="sm:mb-5">
              {" "}
              {/* Add margin bottom */}
              <HomePagePostCard
                key={post.id}
                post={post}
                onViewComments={onViewComments}
              />
            </div>
          );
        }}
      />
    </div>
  );
}
export default RenderedPosts;
