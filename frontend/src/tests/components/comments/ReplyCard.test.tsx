// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import ReplyCard from "@/components/comments/ReplyCard";
import { isSettled } from "@/tests/support/cache";
import { aComment, aCurrentUser, aReply } from "@/tests/support/fixtures";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

function handleNothing() {}

describe("ReplyCard", () => {
  // Extended: as in CommentCard.test.tsx, the like handlers answer the
  // initial load (not liked, 31) and then the refetch after the toggle
  // (liked, 32). The reply-like endpoints are under /comment-reply-likes,
  // not /comment-likes: wiring the reply's heart to the comment hook would
  // like the parent comment instead.
  it("the heart sends one like for this reply, and the refetched count shows", async () => {
    // Arrange
    let likeCalls = 0;
    server.use(
      http.get(api("/users/me"), () =>
        HttpResponse.json(aCurrentUser({ username: "alice001" })),
      ),
      http.get(api("/comment-reply-likes/comment-reply/11/is-liked"), () =>
        HttpResponse.json(likeCalls > 0),
      ),
      http.get(api("/comment-reply-likes/comment-reply/11/like-count"), () =>
        HttpResponse.json(likeCalls > 0 ? 32 : 31),
      ),
      http.post(api("/comment-reply-likes/comment-reply/11"), () => {
        likeCalls += 1;
        return HttpResponse.json(null);
      }),
    );
    const recorder = recordRequests();
    const { user, store } = renderWithProviders(
      <ReplyCard
        reply={aReply({ id: 11 })}
        comment={aComment({ id: 9 })}
        navigateToSelectedUserProfile={handleNothing}
        postUsername="carol003"
        onEditReply={handleNothing}
      />,
      { auth: { username: "alice001" } },
    );
    expect(await screen.findByText("31")).toBeInTheDocument();

    // Act
    await user.click(screen.getByRole("button", { name: "Like" }));

    // Assert
    expect(await screen.findByText("32")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Like" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(recorder.calls.filter((call) => !call.startsWith("GET"))).toEqual([
      "POST /comment-reply-likes/comment-reply/11",
    ]);
  });
});
