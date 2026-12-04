import {
  useGetCommentReplyCountQuery,
  useGetRepliesByCommentIdInfiniteQuery,
} from "@/api/comments/commentRepliesApi";
import { useCommentLike } from "@/hooks/useCommentLike";
import { usePagedList } from "@/hooks/usePagedList";
import type { GetCommentResponse } from "@/types/response-types";
import { MessageCircle } from "lucide-react";
import { memo, useCallback, useState } from "react";
import ReplyCard from "@/components/comments/ReplyCard";

import { useDeleteCommentMutation } from "@/api/comments/commentApi";
import EditDeleteDropdown from "@/components/common/edit-delete-dropdown";
import LikeButton from "@/components/common/like-button";
import UserAvatar from "@/components/common/user-avatar";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import { formatDate } from "@/utils/helpers";
import { getErrorMessage } from "@/utils/errors";
import { toast } from "sonner";

interface CommentCardProps {
  comment: GetCommentResponse;
  onReply: (commentId: number, username: string) => void;
  navigateToSelectedUserProfile: (username: string) => void;
  postUsername: string;
  focusRef: React.RefObject<HTMLInputElement | null>;
  // content is the current text, to pre-fill the edit input
  onEditComment: (commentId: number, content: string) => void;
  onEditReply: (replyId: number, content: string) => void;
}

const CommentCard = memo(
  ({
    comment,
    onReply,
    navigateToSelectedUserProfile,
    postUsername,
    onEditComment,
    onEditReply,
    focusRef,
  }: CommentCardProps) => {
    const { isMe } = useCurrentUser();
    // Each comment now has its own showReplies state
    const [showReplies, setShowReplies] = useState(false);

    const {
      isCommentLiked,
      commentLikeCount,
      isTogglingCommentLike,
      toggleCommentLike,
    } = useCommentLike(comment.id);

    const { data: commentReplyCount } = useGetCommentReplyCountQuery(
      comment?.id ?? 0,
      {
        skip: !comment?.id || comment.id === 0,
      },
    );

    const [deleteComment] = useDeleteCommentMutation();

    // // highlight the comment being edited
    // const isCommentBeingEdited =
    //   editMode.isEditing && editMode.commentId === comment.id;

    const handleDeleteComment = useCallback(async () => {
      try {
        await deleteComment(comment.id).unwrap();
      } catch (error) {
        toast.error("Couldn't delete the comment.", {
          description: getErrorMessage(error),
        });
      }
    }, [comment.id, deleteComment]);

    // Fetch replies when showReplies is true, a page at a time
    const repliesQuery = useGetRepliesByCommentIdInfiniteQuery(
      { commentId: comment.id },
      { skip: !showReplies },
    );
    const {
      // Not the query's isLoading: that stays false while retrying after an error
      isLoadingFirstPage: isRepliesLoading,
      items: replies,
      loadMore: loadMoreReplies,
      hasNextPage: hasMoreReplies,
      isFetchingNextPage: isFetchingMoreReplies,
      isListError: isRepliesError,
      isLoadMoreError: isLoadMoreRepliesError,
    } = usePagedList(repliesQuery);

    function handleRetryReplies() {
      void repliesQuery.refetch();
    }

    // Matches the backend: only the author edits; the post owner can also delete
    const canEdit = isMe(comment.appUser.username);
    const canDelete = canEdit || isMe(postUsername);

    return (
      <div className={`py-2.5`}>
        <div className="flex items-start gap-3">
          {/* Profile Picture */}
          <UserAvatar
            src={comment.appUser.profilePictureUrl}
            alt={comment.appUser.username}
            className="size-8 shrink-0 cursor-pointer rounded-full object-cover ring-1 ring-border"
            loading="lazy"
            decoding="async"
            onClick={() => {
              navigateToSelectedUserProfile(comment.appUser.username);
            }}
          />

          {/* Comment Content */}
          <div className="min-w-0 flex-1">
            <div className="flex items-center justify-between">
              <div className="flex min-w-0 items-baseline gap-2">
                <span
                  className="cursor-pointer text-sm font-semibold hover:opacity-70"
                  onClick={() => {
                    navigateToSelectedUserProfile(comment.appUser.username);
                  }}
                >
                  {comment.appUser.username}
                </span>
                <span className="hidden text-xs text-muted-foreground [@media(min-width:745px)]:block">
                  {formatDate(comment.createdAt)}
                </span>
              </div>
              <EditDeleteDropdown
                canEdit={canEdit}
                canDelete={canDelete}
                entityId={comment.id}
                handleEntityDelete={handleDeleteComment}
                handleEntityEdit={() =>
                  onEditComment(comment.id, comment.content)
                }
              />
            </div>

            <div className="mb-1.5">
              <span className="whitespace-pre-line break-words text-sm leading-snug text-foreground">
                {comment.content}
              </span>
            </div>

            {/* Comment Actions */}
            <div className="flex items-center">
              <LikeButton
                isLiked={isCommentLiked}
                likeCount={commentLikeCount}
                isToggling={isTogglingCommentLike}
                onToggle={toggleCommentLike}
              />
              <MessageCircle
                className="size-3.5 -scale-x-100 cursor-pointer text-muted-foreground transition-opacity hover:opacity-60"
                onClick={() => {
                  onReply(comment.id, comment.appUser.username);
                  setShowReplies(true);
                  focusRef.current?.focus();
                }}
              />
              <span className="pl-1 text-xs font-medium text-muted-foreground">
                {commentReplyCount}
              </span>
            </div>

            {/* View Replies Button */}
            {commentReplyCount! > 0 && (
              <button
                onClick={() => setShowReplies(!showReplies)}
                className="mt-2 flex items-center gap-3 text-xs font-semibold text-muted-foreground before:h-px before:w-6 before:bg-muted-foreground/50 hover:text-foreground"
              >
                {showReplies
                  ? "Hide replies"
                  : `View ${commentReplyCount} ${
                      commentReplyCount === 1 ? "reply" : "replies"
                    }`}
              </button>
            )}
            {/* Replies Section: loading, then failed (with a retry), then the
                replies, and "No replies yet" only for a list that loaded empty */}
            {showReplies && (
              <div>
                {isRepliesLoading ? (
                  <div className="mt-2 text-xs text-muted-foreground">
                    Loading replies...
                  </div>
                ) : isRepliesError ? (
                  <button
                    onClick={handleRetryReplies}
                    className="mt-2 text-xs font-semibold text-destructive hover:opacity-70"
                  >
                    Couldn't load replies. Try again
                  </button>
                ) : replies.length > 0 ? (
                  <>
                    {replies.map((reply) => (
                      <ReplyCard
                        key={reply.id}
                        reply={reply}
                        navigateToSelectedUserProfile={
                          navigateToSelectedUserProfile
                        }
                        postUsername={postUsername}
                        comment={comment}
                        onEditReply={onEditReply}
                        //
                      />
                    ))}
                    {hasMoreReplies && (
                      <button
                        onClick={loadMoreReplies}
                        disabled={isFetchingMoreReplies}
                        className="mt-2 text-xs font-semibold text-muted-foreground hover:text-foreground"
                      >
                        {isFetchingMoreReplies
                          ? "Loading replies..."
                          : isLoadMoreRepliesError
                            ? "Couldn't load more replies. Try again"
                            : "View more replies"}
                      </button>
                    )}
                  </>
                ) : (
                  <div className="mt-2 text-xs text-muted-foreground">
                    No replies yet
                  </div>
                )}
              </div>
            )}
          </div>
        </div>
      </div>
    );
  },
  (prevProps, nextProps) => {
    // Only re-render if the comment (id or edited content) changed. The edit/reply
    // callbacks from ViewPostModal are stable (useCallback with [dispatch] only).
    const commentUnchanged =
      prevProps.comment.id === nextProps.comment.id &&
      prevProps.comment.content === nextProps.comment.content;
    const callbacksUnchanged = prevProps.onReply === nextProps.onReply;

    return commentUnchanged && callbacksUnchanged;
  },
);

CommentCard.displayName = "CommentCard";

export default CommentCard;
