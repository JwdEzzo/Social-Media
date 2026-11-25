import { beforeEach, describe, expect, it } from "vitest";
import { postApi } from "@/api/posts/postApi";
import { searchApi } from "@/api/search/searchApi";
import {
  answerEveryRequest,
  refetchesAfter,
  requestSentBy,
} from "@/tests/support/cache";
import { makeTestStore } from "@/tests/support/render";

const e = searchApi.endpoints;

beforeEach(() => {
  answerEveryRequest();
});

describe("searchApi request shape", () => {
  // SearchController's mappings. The searched term is the `q` query param
  // (@RequestParam("q")); the recents endpoints read the user from the token.
  it.each([
    [
      // users page by id,asc like every user list, so pages don't shift
      "searchUsersByUsername",
      e.searchUsersByUsername.initiate("ali"),
      {
        method: "GET",
        path: "/searches/search",
        query: { q: "ali", page: "0", size: "10", sort: "id,asc" },
      },
    ],
    [
      "getPostsByDescription",
      e.getPostsByDescription.initiate("sunset"),
      {
        method: "GET",
        path: "/searches/search-posts/containing",
        query: { q: "sunset", page: "0", size: "10", sort: "createdAt,desc" },
      },
    ],
    [
      "getSearchesForUser",
      e.getSearchesForUser.initiate(),
      {
        method: "GET",
        path: "/searches/recent",
        query: { page: "0", size: "10", sort: "createdAt,desc" },
      },
    ],
    [
      "createRecentSearch",
      e.createRecentSearch.initiate({ searchTerm: "ali" }),
      { method: "POST", path: "/searches/recent", body: { searchTerm: "ali" } },
    ],
    [
      "deleteSearchForUser",
      e.deleteSearchForUser.initiate(3),
      { method: "DELETE", path: "/searches/recent/3", body: undefined },
    ],
    [
      "deleteAllSearchesForUser",
      e.deleteAllSearchesForUser.initiate(),
      { method: "DELETE", path: "/searches/recent", body: undefined },
    ],
  ] as const)("%s", async (_name, action, expected) => {
    const request = await requestSentBy(makeTestStore(), action);

    expect(request).toMatchObject(expected);
  });

  // Each of these characters breaks the request a different way if the term
  // isn't encoded: # ends the URL (the server would search "sun"), & starts a
  // new param, / and ? change the path, and a bare % is a malformed escape.
  // The term arriving whole in `q`, with the path untouched, shows it was
  // encoded. Both searches put the term in the same place.
  it.each([
    [
      "searchUsersByUsername",
      e.searchUsersByUsername.initiate("sun#set & a/b?c 100%"),
      "/searches/search",
    ],
    [
      "getPostsByDescription",
      e.getPostsByDescription.initiate("sun#set & a/b?c 100%"),
      "/searches/search-posts/containing",
    ],
  ] as const)(
    "%s sends a term with URL characters intact in q",
    async (_name, action, path) => {
      const request = await requestSentBy(makeTestStore(), action);

      expect(request.path).toBe(path);
      expect(request.query.q).toBe("sun#set & a/b?c 100%");
    },
  );
});

describe("searchApi cache invalidation", () => {
  // The search page with results for both searches and the recents list
  // open. Saving or removing a recent term changes only the recents list:
  // re-running the two searches would be wasted requests.
  const searchPage = () => [
    e.getSearchesForUser.initiate(),
    e.searchUsersByUsername.initiate("ali"),
    e.getPostsByDescription.initiate("sunset"),
  ];

  it.each([
    [
      "createRecentSearch",
      e.createRecentSearch.initiate({ searchTerm: "ali" }),
      "POST /searches/recent",
    ],
    [
      "deleteSearchForUser",
      e.deleteSearchForUser.initiate(3),
      "DELETE /searches/recent/3",
    ],
    [
      "deleteAllSearchesForUser",
      e.deleteAllSearchesForUser.initiate(),
      "DELETE /searches/recent",
    ],
  ] as const)(
    "%s refetches only the recent searches",
    async (_name, mutation, expectedSent) => {
      const { sent, refetched } = await refetchesAfter(
        makeTestStore(),
        searchPage(),
        mutation,
      );

      expect(sent).toBe(expectedSent);
      expect(refetched).toEqual(["GET /searches/recent"]);
    },
  );

  // Post search results carry { Post, LIST }, the tag every post mutation
  // clears, so a post deleted while it's in the results drops out of them
  // instead of opening a 404. The user search is unaffected.
  it("post search results refetch when a post is deleted", async () => {
    const { refetched } = await refetchesAfter(
      makeTestStore(),
      [
        e.getPostsByDescription.initiate("sunset"),
        e.searchUsersByUsername.initiate("ali"),
      ],
      postApi.endpoints.deletePostByPostId.initiate({
        postId: 5,
        username: "alice001",
      }),
    );

    expect(refetched).toEqual(["GET /searches/search-posts/containing"]);
  });
});
