import {
  Card,
  CardContent,
  CardDescription,
  CardFooter,
  CardHeader,
  CardTitle,
} from "@/components/ui/card";
import type { GetPostResponse } from "@/types/response-types";
import { Bookmark, Heart, MessageCircle, Send } from "lucide-react";
import { memo } from "react";
import { useNavigateToProfile } from "@/hooks/useNavigateToProfile";
import FollowButton from "@/components/custom/follow-button";
import { usePostActions } from "@/hooks/usePostActions";
import UserAvatar from "@/components/custom/user-avatar";
import { usePostStats } from "@/hooks/usePostStats";
import { formatDate } from "@/utils/helpers";

interface HomePagePostCardProps {
  post: GetPostResponse;
  onViewComments: (postId: number) => void;
}

const HomePagePostCard = memo(
  ({ post, onViewComments }: HomePagePostCardProps) => {
    const navigateToProfile = useNavigateToProfile();
    const {
      handleTogglePostLike,
      isTogglingPostLike,
      handleToggleSavePost,
      isTogglingSavePost,
    } = usePostActions();

    const {
      postLikeCount,
      postCommentCount,
      postSaveCount,
      isPostLiked,
      isPostSaved,
    } = usePostStats(post.id);

    // Double-clicking the image only ever likes; the heart button is the toggle
    function handleImageDoubleClick() {
      if (!isPostLiked) handleTogglePostLike(post.id);
    }

    return (
      <div className="w-full">
        <Card className="w-full gap-0 rounded-none border-x-0 border-t-0 border-border bg-background py-0 shadow-none sm:rounded-lg sm:border">
          <CardHeader className="gap-0 px-0">
            <CardTitle className="px-3 py-3 text-sm">
              <div className="flex items-center gap-3 justify-between">
                <div className="flex min-w-0 items-center gap-2.5">
                  {/* Profile Picture with lazy loading */}
                  <UserAvatar
                    src={post.profilePictureUrl}
                    alt={post.description}
                    className="size-8 cursor-pointer rounded-full object-cover ring-1 ring-border"
                    loading="lazy"
                    decoding="async"
                    onClick={() => navigateToProfile(post.username)}
                  />
                  <h1
                    className="cursor-pointer truncate text-sm font-semibold hover:opacity-70"
                    onClick={() => navigateToProfile(post.username)}
                  >
                    {post.username}
                  </h1>
                  <FollowButton username={post.username} />
                </div>
                {/* <MoreHorizontal className="h-6 w-6 cursor-pointer" /> */}
              </div>
            </CardTitle>
            <CardDescription className="text-foreground">
              <div className="aspect-square w-full overflow-hidden bg-muted">
                {/* Post image with lazy loading and async decoding */}
                <img
                  src={post.imageUrl}
                  alt={post.description}
                  loading="lazy"
                  decoding="async"
                  className="size-full object-cover"
                  onDoubleClick={handleImageDoubleClick}
                />
              </div>
            </CardDescription>
            {/*  Post Actions */}
            <div className="flex items-center justify-between px-3 pt-3">
              <div className="flex items-center">
                <button
                  type="button"
                  aria-label="Like"
                  aria-pressed={isPostLiked ?? false}
                  className="inline-flex border-0 bg-transparent p-0"
                  onClick={() => handleTogglePostLike(post.id)}
                >
                  <Heart
                    className={`size-6 cursor-pointer text-foreground transition-[color,opacity,transform] hover:opacity-60 active:scale-90 ${
                      isPostLiked
                        ? "fill-current text-red-500 dark:text-red-500"
                        : ""
                    } ${isTogglingPostLike ? "opacity-50 cursor-not-allowed" : ""}`}
                  />
                </button>
                <span className="pr-3 pl-1.5 text-sm font-semibold text-foreground">
                  {postLikeCount}
                </span>
                <MessageCircle
                  className="size-6 -scale-x-100 cursor-pointer text-foreground transition-opacity hover:opacity-60"
                  onClick={() => onViewComments(post.id)}
                />
                <span className="pr-3 pl-1.5 text-sm font-semibold text-foreground">
                  {postCommentCount}
                </span>
                <Send className="size-6 cursor-pointer text-foreground transition-opacity hover:opacity-60" />
              </div>
              <div className="flex items-center">
                <button
                  type="button"
                  aria-label="Save"
                  aria-pressed={isPostSaved ?? false}
                  className="inline-flex border-0 bg-transparent p-0"
                  onClick={() => handleToggleSavePost(post.id)}
                >
                  <Bookmark
                    className={`size-6 cursor-pointer text-foreground transition-[opacity,transform] hover:opacity-60 active:scale-90 ${
                      isPostSaved ? "fill-current" : ""
                    } ${isTogglingSavePost ? "opacity-50 cursor-not-allowed" : ""}`}
                  />
                </button>
                <span className="pr-3 pl-1.5 text-sm font-semibold text-foreground">
                  {postSaveCount}
                </span>
              </div>
            </div>
          </CardHeader>
          <CardContent className="px-3 pt-2 text-sm leading-snug">
            <div>
              <span className="font-semibold">{post.username} : </span>
              <span>{post.description}</span>
              <div
                className="mt-1.5 w-fit cursor-pointer text-muted-foreground hover:underline"
                onClick={() => onViewComments(post.id)}
              >
                View Comments...
              </div>
            </div>
          </CardContent>
          <CardFooter className="px-3 pt-1.5 pb-4 text-xs tracking-wide text-muted-foreground">
            {formatDate(post.createdAt)}
          </CardFooter>
        </Card>
      </div>
    );
  },
  (prevProps, nextProps) => {
    // This function determines if the component should re-render
    // Return TRUE = skip re-render (props are the same)
    // Return FALSE = do re-render (props changed)

    // Check if the post itself changed
    // We only compare the post ID because the hooks inside will handle
    // fetching the latest like/save/comment counts and the toggling state
    const postUnchanged = prevProps.post.id === nextProps.post.id;

    // Check if the callback is the same reference
    // (it will be, since HomePage wraps it in useCallback)
    const callbackUnchanged =
      prevProps.onViewComments === nextProps.onViewComments;

    // Only re-render if the post ID or the callback changed
    return postUnchanged && callbackUnchanged;
  },
);

HomePagePostCard.displayName = "HomePagePostCard";

export default HomePagePostCard;
