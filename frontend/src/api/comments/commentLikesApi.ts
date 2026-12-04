import { api } from "@/api/api";

export const commentLikesApi = api.injectEndpoints({
  endpoints: (builder) => ({
    toggleCommentLike: builder.mutation<void, number>({
      query: (commentId) => ({
        url: `/comment-likes/comment/${commentId}`,
        method: "POST",
      }),
      invalidatesTags: (_result, _error, commentId) => [
        { type: "CommentLike", id: commentId },
      ],
    }),
    getCommentLikeCount: builder.query<number, number>({
      query: (commentId) => ({
        url: `/comment-likes/comment/${commentId}/like-count`,
        method: "GET",
      }),
      providesTags: (_result, _error, commentId) => [
        { type: "CommentLike", id: commentId },
      ],
    }),
    isCommentLiked: builder.query<boolean, number>({
      query: (commentId) => ({
        url: `/comment-likes/comment/${commentId}/is-liked`,
        method: "GET",
      }),
      providesTags: (_result, _error, commentId) => [
        { type: "CommentLike", id: commentId },
      ],
    }),
  }),
});

export const {
  useToggleCommentLikeMutation,
  useGetCommentLikeCountQuery,
  useIsCommentLikedQuery,
} = commentLikesApi;
