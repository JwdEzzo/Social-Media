import { beforeEach, describe, expect, it } from "vitest";
import { postApi } from "@/api/posts/postApi";
import { postLikesApi } from "@/api/posts/postLikesApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { makeTestStore } from "@/tests/support/render";

const e = postApi.endpoints;
const paging = { page: "0", size: "10", sort: "createdAt,desc" };

beforeEach(() => {
  answerEveryRequest();
});

describe("postApi request shape", () => {
  // Each row is what the backend's PostController maps. A wrong path or
  // method is a 404/405 the UI shows as "Something went wrong"; a missing
  // sort reorders the feed between pages.
  it.each([
    ["getPosts", e.getPosts.initiate(), "GET", "/posts", paging],
    [
      "getPostsExcludingCurrentUser",
      e.getPostsExcludingCurrentUser.initiate(),
      "GET",
      "/posts/excluded",
      paging,
    ],
    [
      "getPostsLikedByCurrentUser",
      e.getPostsLikedByCurrentUser.initiate(),
      "GET",
      "/posts/liked-by-me",
      paging,
    ],
    [
      "getPostsSavedByCurrentUser",
      e.getPostsSavedByCurrentUser.initiate(),
      "GET",
      "/posts/saved-by-me",
      paging,
    ],
    [
      "getFollowingPostsByUserId",
      e.getFollowingPostsByUserId.initiate(),
      "GET",
      "/posts/my-followers",
      paging,
    ],
    [
      "getPostsByUsername",
      e.getPostsByUsername.initiate("bob002"),
      "GET",
      "/posts/user/bob002",
      paging,
    ],
    [
      "getPrivateAccountPostsUserFollows",
      e.getPrivateAccountPostsUserFollows.initiate({
        privateAccountUsername: "bob002",
      }),
      "GET",
      "/posts/private-account/bob002",
      paging,
    ],
    [
      "getPostsCount",
      e.getPostsCount.initiate("bob002"),
      "GET",
      "/posts/user/bob002/count",
      {},
    ],
    ["getPostById", e.getPostById.initiate(5), "GET", "/posts/get-by-id/5", {}],
    [
      "deletePostByPostId",
      e.deletePostByPostId.initiate({ postId: 5, username: "alice001" }),
      "DELETE",
      "/posts/delete/5",
      {},
    ],
  ] as const)("%s", async (_name, action, method, path, query) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject({ method, path, query });
  });

  // The multipart part names are the backend's @RequestParam names. A
  // renamed part is a 400 on the server, and the upload fails for everyone
  // (B48 was a renamed part).
  it("uploadPost sends the description and the image as multipart parts", async () => {
    const image = new File(["png"], "cat.png", { type: "image/png" });

    const request = await requestSentBy(
      makeTestStore(),
      e.uploadPost.initiate({ description: "A cat", image }),
    );

    expect(request).toMatchObject({ method: "POST", path: "/posts/upload" });
    const body = request.body as FormData;
    expect([...body.keys()]).toEqual(["description", "image"]);
    expect(body.get("description")).toBe("A cat");
    expect(body.get("image")).toBeInstanceOf(File);
    expect((body.get("image") as File).name).toBe("cat.png");
  });

  it("editPostWithUpload sends the new description and image as multipart parts", async () => {
    const image = new File(["png"], "dog.png", { type: "image/png" });

    const request = await requestSentBy(
      makeTestStore(),
      e.editPostWithUpload.initiate({ postId: 5, description: "A dog", image }),
    );

    expect(request).toMatchObject({
      method: "PUT",
      path: "/posts/edit-with-upload/5",
    });
    const body = request.body as FormData;
    expect([...body.keys()]).toEqual(["description", "image"]);
    expect(body.get("image")).toBeInstanceOf(File);
  });

  // Editing only the caption keeps the old image: PostService only replaces
  // the image when the part is present and non-empty. Sending a part for an
  // unpicked image (`undefined` appended as the string "undefined") would be
  // a non-file value where the server binds a MultipartFile.
  it("editPostWithUpload leaves out the image part when no new image is picked", async () => {
    const request = await requestSentBy(
      makeTestStore(),
      e.editPostWithUpload.initiate({ postId: 5, description: "Caption only" }),
    );

    const body = request.body as FormData;
    expect([...body.keys()]).toEqual(["description"]);
  });
});

describe("postApi cache invalidation", () => {
  // The queries a profile page plus an open post would have mounted
  const mounted = () => [
    e.getPosts.initiate(),
    e.getPostsByUsername.initiate("alice001"),
    e.getPostsCount.initiate("alice001"),
    e.getPostsCount.initiate("bob002"),
    e.getPostById.initiate(5),
    e.getPostById.initiate(6),
    postLikesApi.endpoints.getPostLikeCount.initiate(5),
  ];

  // uploadPost invalidates the bare "Post" type, i.e. every entry with any
  // Post tag: every list, every open post and every user's count. It doesn't
  // know the uploader's username, so that's how it reaches their count. The
  // like count (PostLike) stays.
  it("uploadPost refetches every Post-tagged query, but not like counts", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      mounted(),
      e.uploadPost.initiate({
        description: "New",
        image: new File(["png"], "new.png"),
      }),
    );

    expect(sent).toBe("POST /posts/upload");
    expect(refetched).toEqual([
      "GET /posts",
      "GET /posts/get-by-id/5",
      "GET /posts/get-by-id/6",
      "GET /posts/user/alice001",
      "GET /posts/user/alice001/count",
      "GET /posts/user/bob002/count",
    ]);
  });

  // The edited post and every list showing it; another post's modal and the
  // counts don't change, so they mustn't refetch.
  it("editPostWithUpload refetches that post and the post lists only", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      mounted(),
      e.editPostWithUpload.initiate({ postId: 5, description: "Edited" }),
    );

    expect(sent).toBe("PUT /posts/edit-with-upload/5");
    expect(refetched).toEqual([
      "GET /posts",
      "GET /posts/get-by-id/5",
      "GET /posts/user/alice001",
    ]);
  });

  // Deleting drops the post from every list and lowers its owner's count
  // (the username arg); another user's count stays.
  it("deletePostByPostId refetches the lists and the owner's post count", async () => {
    const { sent, refetched } = await refetchesAfter(
      makeTestStore(),
      mounted(),
      e.deletePostByPostId.initiate({ postId: 5, username: "alice001" }),
    );

    expect(sent).toBe("DELETE /posts/delete/5");
    expect(refetched).toEqual([
      "GET /posts",
      "GET /posts/get-by-id/5",
      "GET /posts/user/alice001",
      "GET /posts/user/alice001/count",
    ]);
  });
});
