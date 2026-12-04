import {
  useDeletePostByPostIdMutation,
  useGetPostByIdQuery,
} from "@/api/posts/postApi";
import {
  useCreateCommentMutation,
  useEditCommentMutation,
  useGetCommentsByPostIdInfiniteQuery,
} from "@/api/comments/commentApi";
import { usePagedList } from "@/hooks/usePagedList";
import { usePostActions } from "@/hooks/usePostActions";
import LoadMoreTrigger from "@/components/common/load-more-trigger";
import { Button } from "@/components/ui/button";
import { Card, CardDescription } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import {
  Bookmark,
  Edit,
  Heart,
  MessageCircle,
  MoreHorizontal,
  Share2,
  Trash2,
} from "lucide-react";
import {
  useState,
  useCallback,
  useRef,
  useEffect,
  type FormEvent,
} from "react";
import CommentCard from "@/components/comments/CommentCard";
import ViewPostLikesModal from "@/components/posts/ViewPostLikesModal";
import "@/components/css/scrollbar.css";
import { useDispatch, useSelector } from "react-redux";
import {
  closePostModal,
  saveModalScrollPosition,
} from "@/slices/viewPostSlice";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { useNavigate } from "react-router-dom";
import {
  useCreateReplyMutation,
  useEditReplyMutation,
} from "@/api/comments/commentRepliesApi";
import { useNavigateToProfile } from "@/hooks/useNavigateToProfile";
import type { RootState } from "@/store/store";
import { enterReplyMode, resetReplyMode } from "@/slices/replyModeSlice";
import {
  closeEditMode,
  enterEditCommentMode,
  enterEditReplyMode,
} from "@/slices/editModeSlice";
import UserAvatar from "@/components/common/user-avatar";
import { usePostStats } from "@/hooks/usePostStats";
import { skipToken } from "@reduxjs/toolkit/query";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import Spinner from "@/components/common/spinner";
import { StatusCard } from "@/components/common/status-card";
import { formatDate } from "@/utils/helpers";
import { MAX_TEXT_LENGTH } from "@/utils/limits";
import { getPostModalView } from "@/components/posts/post-modal-view";
import { getErrorMessage } from "@/utils/errors";
import { toast } from "sonner";

// The post viewer opened from a post tile or "View Comments". Whether it's open and
// which post it shows live in the viewPostModal slice (openPostModal / closePostModal),
// so a page only needs to render <ViewPostModal /> once and dispatch openPostModal.
function ViewPostModal() {
  //
  const { isOpen, selectedPostId, modalScrollPosition } = useSelector(
    (state: RootState) => state.viewPostModal,
  );
  const { loggedInUser, isMe } = useCurrentUser();

  const {
    handleTogglePostLike,
    isTogglingPostLike,
    handleToggleSavePost,
    isTogglingSavePost,
  } = usePostActions();

  const [newComment, setNewComment] = useState<string>("");
  const focusRef = useRef<HTMLInputElement>(null);
  const [isLikesOpen, setIsLikesOpen] = useState<boolean>(false);

  const {
    isEditing,
    commentId: editCommentId,
    replyId: editReplyId,
    editType,
  } = useSelector((state: RootState) => state.editModeSlice);

  const {
    isReplying,
    commentId: replyCommentId,
    username: replyUsername,
  } = useSelector((state: RootState) => state.replyModeSlice);

  // Ref to track scroll position in the comments area
  const scrollContainerRef = useRef<HTMLDivElement>(null);

  // Redux actions
  const dispatch = useDispatch();
  const navigate = useNavigate();
  const navigateToProfile = useNavigateToProfile();
  const scrollPositionRef = useRef<number>(0);

  const [createComment, { isLoading: isCreateLoading }] =
    useCreateCommentMutation();
  const [createReply, { isLoading: isReplyLoading }] = useCreateReplyMutation();
  const [editComment, { isLoading: isEditCommentLoading }] =
    useEditCommentMutation();
  const [editReply, { isLoading: isEditReplyLoading }] = useEditReplyMutation();

  // True while any of the four comment-box requests is in flight
  const isSubmitting =
    isCreateLoading ||
    isReplyLoading ||
    isEditCommentLoading ||
    isEditReplyLoading;

  // Set when a comment/reply/edit fails; cleared on the next submit or mode change.
  // Kept in local state (not the mutations' isError) because the mode callbacks
  // below can only use stable functions, and setState is stable.
  const [isSubmitError, setIsSubmitError] = useState<boolean>(false);

  // B8: a half-typed comment is thrown away when the modal closes or shows a
  // different post (reply/edit mode reset in their slices on the same events).
  // This component stays mounted while closed, so its local state would
  // otherwise carry over. Adjusting state during render on a key change is
  // React's recommended alternative to an effect here.
  const composerKey = isOpen ? selectedPostId : null;
  const [prevComposerKey, setPrevComposerKey] = useState(composerKey);
  if (composerKey !== prevComposerKey) {
    setPrevComposerKey(composerKey);
    setNewComment("");
    setIsSubmitError(false);
  }

  // Fetch comments for the current post, a page at a time
  const commentsQuery = useGetCommentsByPostIdInfiniteQuery(
    { postId: selectedPostId! },
    { skip: !selectedPostId },
  );

  const { isLoading: isCommentsLoading, refetch: refetchComments } =
    commentsQuery;

  const {
    items: comments,
    loadMore: loadMoreComments,
    hasNextPage: hasMoreComments,
    isFetchingNextPage: isFetchingMoreComments,
    isListError: isCommentsError,
    isLoadMoreError: isLoadMoreCommentsError,
  } = usePagedList(commentsQuery);

  // Fetch post details. currentData, not data: data keeps the previous post
  // while this one loads or after it fails
  const {
    currentData: post,
    isLoading: isPostLoading,
    isError: isPostError,
    refetch: refetchPost,
  } = useGetPostByIdQuery(selectedPostId ?? skipToken);

  const {
    postSaveCount,
    postCommentCount,
    postLikeCount,
    isPostLiked,
    isPostSaved,
  } = usePostStats(post?.id);

  // Double-clicking the image only ever likes; the heart button is the toggle
  function handleImageDoubleClick(postId: number) {
    if (!isPostLiked) handleTogglePostLike(postId);
  }

  // Mutation for deleting the post
  const [deletePostById, { isLoading: isPostDeleting }] =
    useDeletePostByPostIdMutation();

  // Draft, reply and edit state are reset by the composerKey check above and
  // the reply/edit slices, which covers every way the modal closes
  function handleCloseViewModal(): void {
    dispatch(closePostModal());
  }

  // Lock page scrolling behind the modal while it's open
  useEffect(() => {
    if (!isOpen) return;
    document.body.style.overflow = "hidden";
    return () => {
      document.body.style.overflow = "unset";
    };
  }, [isOpen]);

  function navigateToSelectedUserProfile(username: string): void {
    // Save current modal scroll position before navigating
    if (scrollContainerRef.current) {
      dispatch(saveModalScrollPosition(scrollContainerRef.current.scrollTop));
    }

    navigateToProfile(username, {
      state: { fromModal: true, previousPostId: selectedPostId },
    });
    dispatch(closePostModal({ preserveState: true }));
    window.scrollTo(0, 0);
  }

  const view = getPostModalView({
    selectedPostId,
    loadedPostId: post?.id,
    isPostLoading,
    isCommentsLoading,
    isPostError,
    isCommentsError,
    isPostDeleting,
  });
  const isContentShown = isOpen && view === "ready";

  // Restore the scroll position saved before visiting a profile, once: the
  // scroll container only exists once the post and comments are shown, and
  // clearing the value keeps later comment changes from snapping back to it
  useEffect(() => {
    const container = scrollContainerRef.current;
    if (!isContentShown || !container || modalScrollPosition <= 0) return;
    container.scrollTop = modalScrollPosition;
    dispatch(saveModalScrollPosition(0));
  }, [isContentShown, modalScrollPosition, dispatch]);

  // Callback to handle adding a new comment or reply
  const handleAddComment = useCallback(
    async (e: FormEvent) => {
      e.preventDefault();
      if (!newComment.trim() || !selectedPostId) return;

      if (scrollContainerRef.current) {
        scrollPositionRef.current = scrollContainerRef.current.scrollTop;
      }

      setIsSubmitError(false);

      // Edit is checked before reply, in the same order as the button label and
      // placeholder, so the action always matches what the button says
      try {
        if (isEditing && editType === "comment" && editCommentId) {
          await editComment({
            content: newComment,
            commentId: editCommentId,
          }).unwrap();
          dispatch(closeEditMode());
        } else if (isEditing && editType === "reply" && editReplyId) {
          await editReply({
            content: newComment,
            replyId: editReplyId,
          }).unwrap();
          dispatch(closeEditMode());
        } else if (isReplying && replyCommentId) {
          await createReply({
            content: newComment,
            commentId: replyCommentId,
          }).unwrap();
          dispatch(resetReplyMode());
        } else if (!isReplying && !isEditing) {
          await createComment({
            content: newComment,
            postId: selectedPostId,
          }).unwrap();
        }

        setNewComment("");
      } catch (error) {
        console.error("Failed to add comment/reply:", error);
        setIsSubmitError(true);
      }
    },
    [
      newComment,
      selectedPostId,
      isReplying,
      replyCommentId,
      isEditing,
      editType,
      editCommentId,
      editReplyId,
      createReply,
      createComment,
      editComment,
      editReply,
      dispatch,
    ],
  );

  // The three callbacks below are passed to memoized CommentCard/ReplyCard, whose
  // comparators ignore them. So they must never change (deps: [dispatch] only), or
  // the cards would keep calling a stale copy. That's why they reset the other mode
  // unconditionally instead of reading isEditing/isReplying: both resets do
  // nothing when that mode isn't on.

  // Callback to enter reply mode for a specific comment
  const handleReplyToComment = useCallback(
    (commentId: number, username: string) => {
      // Always clear edit mode when entering reply mode
      dispatch(closeEditMode());

      // Enter reply mode for the specified comment
      dispatch(enterReplyMode({ commentId, username }));

      // Clear the comment text field and any error from a previous attempt
      setNewComment("");
      setIsSubmitError(false);
    },
    [dispatch],
  );

  // Callback to enter edit mode for a specific comment
  const handleEditComment = useCallback(
    (commentId: number, content: string) => {
      // clear reply mode when entering edit mode
      dispatch(resetReplyMode());

      // Enter edit mode for the specified comment
      dispatch(enterEditCommentMode(commentId));

      // Start from the comment's current text
      setNewComment(content);
      setIsSubmitError(false);
    },
    [dispatch],
  );

  const handleEditReply = useCallback(
    (replyId: number, content: string) => {
      dispatch(resetReplyMode());
      dispatch(enterEditReplyMode(replyId));
      setNewComment(content);
      setIsSubmitError(false);
    },
    [dispatch],
  );

  // Callback to cancel reply mode
  const cancelReplyMode = useCallback(() => {
    dispatch(resetReplyMode());
    setNewComment("");
    setIsSubmitError(false);
  }, [dispatch]);

  // callback to cancel edit mode
  const cancelEditMode = useCallback(() => {
    dispatch(closeEditMode());
    setNewComment("");
    setIsSubmitError(false);
  }, [dispatch]);

  // Callback to handle post deletion
  const handleDeletePost = useCallback(async () => {
    if (post) {
      try {
        await deletePostById({
          postId: post.id,
          username: post.username,
        }).unwrap();
        dispatch(closePostModal());
      } catch (error) {
        toast.error("Couldn't delete the post.", {
          description: getErrorMessage(error),
        });
      }
    }
  }, [post, deletePostById, dispatch]);

  if (!isOpen) return null;

  // Show error screen if there are errors loading post or comments
  if (view === "error") {
    return (
      <div
        className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 p-3 sm:p-4 md:p-8"
        onClick={handleCloseViewModal}
      >
        <StatusCard
          className="max-w-md shadow-xl"
          isError
          title="Error Loading Content"
          message={
            isPostError ? "Failed to load post" : "Failed to load comments"
          }
          onRetry={() => {
            if (isPostError) refetchPost();
            if (isCommentsError) refetchComments();
          }}
        >
          <Button variant="outline" onClick={handleCloseViewModal}>
            Close
          </Button>
        </StatusCard>
      </div>
    );
  }

  // Show loading screen while the post loads, or while it's being deleted
  if (view !== "ready" || !post) {
    return (
      <div
        className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 p-3 sm:p-4 md:p-8"
        onClick={handleCloseViewModal}
      >
        <div className="flex flex-col items-center justify-center rounded-xl border border-border bg-card p-8 shadow-xl">
          <Spinner className="mx-auto size-8" />
          <p className="mt-4 text-sm text-muted-foreground">
            {view === "deleting" ? "Deleting Post..." : "Loading post..."}
          </p>
        </div>
      </div>
    );
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 p-3 sm:p-4 md:p-8"
      onClick={handleCloseViewModal}
    >
      <Card
        className="flex h-[88svh] w-full max-w-5xl flex-col gap-0 overflow-hidden rounded-lg border-0 bg-card py-0 shadow-2xl md:h-[85vh] md:flex-row"
        onClick={(e) => e.stopPropagation()}
      >
        {/* Left Side - Image Display */}
        <div className="flex h-[40%] w-full shrink-0 items-center justify-center bg-black md:h-full md:w-[55%]">
          <CardDescription className="size-full">
            <div className="size-full">
              <img
                src={post?.imageUrl}
                alt={post?.description}
                className="size-full object-contain"
                loading="lazy"
                decoding="async"
                onDoubleClick={() => handleImageDoubleClick(post.id)}
              />
            </div>
          </CardDescription>
        </div>

        {/* Right Side - Content */}
        <div className="flex min-h-0 w-full flex-1 flex-col md:w-[45%]">
          {/* Top Header - Contains poster info and actions */}
          <div className="flex shrink-0 items-center justify-between border-b border-border px-4 py-3">
            <div className="flex min-w-0 items-center gap-3">
              <UserAvatar
                src={post?.profilePictureUrl}
                alt={post?.description}
                className="size-8 cursor-pointer rounded-full object-cover ring-1 ring-border"
                loading="lazy"
                decoding="async"
                onClick={() => navigateToSelectedUserProfile(post?.username)}
              />
              <h1 className="cursor-pointer truncate text-sm font-semibold">
                {post?.username}
              </h1>
            </div>
            {/* Dropdown menu for post owner actions (edit/delete) */}
            {isMe(post?.username) && (
              <DropdownMenu>
                <DropdownMenuTrigger asChild>
                  <MoreHorizontal className="size-5 cursor-pointer text-foreground transition-opacity hover:opacity-60" />
                </DropdownMenuTrigger>
                <DropdownMenuContent
                  className="min-w-36 rounded-lg"
                  align="center"
                >
                  {/* Dropdown Content - Edit and Delete */}
                  <DropdownMenuLabel>Actions</DropdownMenuLabel>
                  <DropdownMenuGroup>
                    <div className="flex cursor-pointer items-center justify-between gap-3 pr-2">
                      <DropdownMenuItem
                        className="flex-1 cursor-pointer font-medium"
                        onClick={() => navigate(`/me/posts/${post.id}/edit`)}
                      >
                        Edit
                      </DropdownMenuItem>
                      <Edit className="size-4 text-muted-foreground" />
                    </div>
                    <div
                      className="flex cursor-pointer items-center justify-between gap-3 pr-2"
                      onClick={handleDeletePost}
                    >
                      <DropdownMenuItem className="flex-1 cursor-pointer font-medium text-destructive focus:bg-destructive/10 focus:text-destructive">
                        Delete
                      </DropdownMenuItem>
                      <Trash2 className="size-4 text-destructive/70" />
                    </div>
                  </DropdownMenuGroup>
                </DropdownMenuContent>
              </DropdownMenu>
            )}
          </div>

          {/* Scrollable Content Area - Contains post description and comments */}
          <div
            ref={scrollContainerRef}
            className="min-h-0 flex-1 overflow-y-auto px-4 py-3"
          >
            {/* Post Description Section */}
            <div className="mb-3 flex shrink-0 items-start gap-3">
              <div className="shrink-0">
                <UserAvatar
                  src={post?.profilePictureUrl}
                  alt={post?.description}
                  className="size-8 cursor-pointer rounded-full object-cover ring-1 ring-border"
                  loading="lazy"
                  decoding="async"
                  onClick={() => navigateToSelectedUserProfile(post?.username)}
                />
              </div>
              <div>
                <div className="whitespace-pre-line break-words text-sm leading-snug">
                  {post?.description}
                </div>
                <div className="mt-1.5 text-xs text-muted-foreground">
                  {formatDate(post.createdAt)}
                </div>
              </div>
            </div>

            <hr className="border-border" />
            {/* Comments List */}
            <div>
              {comments.map((comment) => (
                <CommentCard
                  postUsername={post.username}
                  key={`${comment.id}-${comment.content}`}
                  comment={comment}
                  onReply={handleReplyToComment}
                  navigateToSelectedUserProfile={navigateToSelectedUserProfile}
                  onEditComment={handleEditComment}
                  onEditReply={handleEditReply}
                  focusRef={focusRef}
                />
              ))}
              <LoadMoreTrigger
                hasNextPage={hasMoreComments}
                isFetchingNextPage={isFetchingMoreComments}
                isError={isLoadMoreCommentsError}
                onLoadMore={loadMoreComments}
              />
            </div>
          </div>

          {/* Action Bar - Contains like, comment, share, and save buttons */}
          <div className="flex shrink-0 items-center gap-4 border-t border-border px-4 py-2.5">
            <div className="flex items-center justify-between w-full">
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  aria-label="Like"
                  aria-pressed={isPostLiked ?? false}
                  className="inline-flex border-0 bg-transparent p-0"
                  onClick={() => handleTogglePostLike(post?.id ?? 0)}
                >
                  <Heart
                    className={`size-6 cursor-pointer text-foreground transition-[color,opacity,transform] hover:opacity-60 active:scale-90 ${
                      isPostLiked
                        ? "fill-current text-red-500 dark:text-red-500"
                        : ""
                    } ${
                      isTogglingPostLike ? "opacity-50 cursor-not-allowed" : ""
                    }`}
                  />
                </button>
                <span
                  className="cursor-pointer pr-2 text-sm font-semibold text-foreground hover:opacity-60"
                  onClick={() => setIsLikesOpen(true)}
                >
                  {postLikeCount}
                </span>
                <MessageCircle
                  className="size-6 -scale-x-100 cursor-pointer text-foreground transition-opacity hover:opacity-60"
                  onClick={() => {
                    focusRef.current?.focus();
                  }}
                />
                <span className="pr-2 text-sm font-semibold text-foreground">
                  {postCommentCount}
                </span>
                <Share2 className="size-6 cursor-pointer text-foreground transition-opacity hover:opacity-60" />
              </div>
              <div className="flex items-center gap-1.5">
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
                    } ${
                      isTogglingSavePost ? "opacity-50 cursor-not-allowed" : ""
                    }`}
                  />
                </button>
                <span className="pr-2 text-sm font-semibold text-foreground">
                  {postSaveCount}
                </span>
              </div>
            </div>
          </div>

          {/* Comment Input Section - Contains input field and submit button */}
          <div className="shrink-0 border-t border-border px-4 py-3">
            {/* Reply indicator - shows who you're replying to */}
            {isReplying && !isEditing && (
              <div className="mb-2 flex items-center justify-between rounded-md bg-muted px-3 py-1.5">
                <span className="text-xs text-muted-foreground">
                  Replying to{" "}
                  <span className="font-semibold text-foreground">
                    {replyUsername}
                  </span>
                </span>
                <button
                  onClick={cancelReplyMode}
                  className="rounded-sm text-xs font-semibold text-foreground hover:opacity-70 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/50"
                >
                  Cancel
                </button>
              </div>
            )}

            {/* Edit indicator - shows that youre editing the highlighted comment */}
            {isEditing && !isReplying && (
              <div className="mb-2 flex items-center justify-between rounded-md bg-muted px-3 py-1.5">
                <span className="text-xs text-muted-foreground">
                  Editing...
                </span>
                <button
                  onClick={cancelEditMode}
                  className="rounded-sm text-xs font-semibold text-foreground hover:opacity-70 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/50"
                >
                  Cancel
                </button>
              </div>
            )}

            {/* Comment/Reply/Edit Form */}
            <form
              className="flex w-full items-center gap-3"
              onSubmit={handleAddComment}
            >
              <UserAvatar
                src={loggedInUser?.profilePictureUrl}
                alt="Your profile"
                className="size-8 shrink-0 rounded-full object-cover ring-1 ring-border"
                loading="lazy"
                decoding="async"
              />
              <Input
                ref={focusRef}
                maxLength={MAX_TEXT_LENGTH}
                value={newComment}
                onChange={(e) => setNewComment(e.target.value)}
                placeholder={
                  isEditing
                    ? "Edit your comment..."
                    : isReplying
                      ? `Reply to ${replyUsername}...`
                      : "Add a comment..."
                }
                className="h-9 flex-1 rounded-full bg-muted/50 px-4"
              />
              <Button
                type="submit"
                variant="default"
                disabled={isSubmitting}
                size="sm"
                className="rounded-full bg-transparent px-3 font-semibold text-sky-500 shadow-none hover:bg-sky-500/10 hover:text-sky-600 dark:hover:text-sky-400"
              >
                {isSubmitting
                  ? isEditing
                    ? "Saving..."
                    : isReplying
                      ? "Replying..."
                      : "Posting..."
                  : isEditing
                    ? "Save"
                    : isReplying
                      ? "Reply"
                      : "Post"}
              </Button>
            </form>
            {isSubmitError && (
              <p className="mt-2 text-xs text-destructive">
                Something went wrong. Please try again.
              </p>
            )}
          </div>
        </div>

        {/* Inside the Card so its stopPropagation keeps clicks in the likes list from
            reaching the overlay and closing this modal */}
        <ViewPostLikesModal
          isOpen={isLikesOpen}
          onClose={() => setIsLikesOpen(false)}
          postId={post?.id ?? 0}
          navigateToSelectedUserProfile={navigateToSelectedUserProfile}
        />
      </Card>
    </div>
  );
}

export default ViewPostModal;
