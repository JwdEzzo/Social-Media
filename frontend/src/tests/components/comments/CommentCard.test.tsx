// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { createRef } from "react";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import CommentCard from "@/components/comments/CommentCard";
import { isSettled } from "@/tests/support/cache";
import { aComment, aCurrentUser } from "@/tests/support/fixtures";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

function handleNothing() {}

describe("CommentCard", () => {
  // Extended: the like handlers answer twice: the initial load (not liked,
  // 21), then the refetch after the toggle invalidates this comment's like
  // tag (liked, 22). The heart is the shared LikeButton, so this checks the
  // card passes it this comment's state and toggle, not another's.
  it("the heart sends one like for this comment, and the refetched count shows", async () => {
    // Arrange
    let likeCalls = 0;
    server.use(
      http.get(api("/users/me"), () =>
        HttpResponse.json(aCurrentUser({ username: "alice001" })),
      ),
      http.get(api("/comment-replies/comment/9/reply-count"), () =>
        HttpResponse.json(0),
      ),
      http.get(api("/comment-likes/comment/9/is-liked"), () =>
        HttpResponse.json(likeCalls > 0),
      ),
      http.get(api("/comment-likes/comment/9/like-count"), () =>
        HttpResponse.json(likeCalls > 0 ? 22 : 21),
      ),
      http.post(api("/comment-likes/comment/9"), () => {
        likeCalls += 1;
        return HttpResponse.json(null);
      }),
    );
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(
      <CommentCard
        comment={aComment({ id: 9 })}
        onReply={handleNothing}
        navigateToSelectedUserProfile={handleNothing}
        postUsername="carol003"
        onEditComment={handleNothing}
        onEditReply={handleNothing}
        focusRef={createRef<HTMLInputElement>()}
      />,
      { auth: { username: "alice001" } },
    );
    expect(await screen.findByText("21")).toBeInTheDocument();

    // Act
    await user.click(screen.getByRole("button", { name: "Like" }));

    // Assert
    expect(await screen.findByText("22")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Like" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls.filter((call) => !call.startsWith("GET"))).toEqual([
      "POST /comment-likes/comment/9",
    ]);
  });
});
