import {
  useIsReplyLikedQuery,
  useGetReplyLikeCountQuery,
  useToggleReplyLikeMutation,
} from "@/api/comments/commentReplyLikesApi";
import { skipToken } from "@reduxjs/toolkit/query/react";
import { useCallback } from "react";
import { toastOnError } from "@/utils/toast-on-error";

export function useReplyLike(replyId: number | undefined) {
  const id = replyId || skipToken;

  const { data: isReplyLiked } = useIsReplyLikedQuery(id);
  const { data: replyLikeCount } = useGetReplyLikeCountQuery(id);
  const [toggleReplyLikeMutation, { isLoading: isTogglingReplyLike }] =
    useToggleReplyLikeMutation();

  const toggleReplyLike = useCallback(async () => {
    if (!replyId || isTogglingReplyLike) return;
    await toastOnError(
      toggleReplyLikeMutation(replyId).unwrap(),
      "Couldn't update your like on this reply.",
    );
  }, [replyId, isTogglingReplyLike, toggleReplyLikeMutation]);

  return {
    isReplyLiked,
    replyLikeCount,
    isTogglingReplyLike,
    toggleReplyLike,
  };
}
