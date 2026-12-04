import { api } from "@/api/api";

export const commentReplyLikesApi = api.injectEndpoints({
  endpoints: (builder) => ({
    toggleReplyLike: builder.mutation<void, number>({
      query: (replyId) => ({
        url: `/comment-reply-likes/comment-reply/${replyId}`,
        method: "POST",
      }),
      // Tagged by reply id: one like refetches only that reply's count and state (B53)
      invalidatesTags: (_result, _error, replyId) => [
        { type: "CommentReplyLike", id: replyId },
      ],
    }),
    getReplyLikeCount: builder.query<number, number>({
      query: (replyId) => ({
        url: `/comment-reply-likes/comment-reply/${replyId}/like-count`,
        method: "GET",
      }),
      providesTags: (_result, _error, replyId) => [
        { type: "CommentReplyLike", id: replyId },
      ],
    }),
    isReplyLiked: builder.query<boolean, number>({
      query: (replyId) => ({
        url: `/comment-reply-likes/comment-reply/${replyId}/is-liked`,
        method: "GET",
      }),
      providesTags: (_result, _error, replyId) => [
        { type: "CommentReplyLike", id: replyId },
      ],
    }),
  }),
});

export const {
  useToggleReplyLikeMutation,
  useGetReplyLikeCountQuery,
  useIsReplyLikedQuery,
} = commentReplyLikesApi;
