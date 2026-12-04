// @vitest-environment jsdom
import { describe, expect, it } from "vitest";
import { screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import HomePagePostCard from "@/components/posts/HomePagePostCard";
import { isSettled } from "@/tests/support/cache";
import { aCurrentUser, aPost } from "@/tests/support/fixtures";
import { gate } from "@/tests/support/gate";
import { renderWithProviders } from "@/tests/support/render";
import { api, recordRequests, server } from "@/tests/support/server";

// The card shows what the stats endpoints answer: there are no optimistic
// updates, so after a click the heart and the count change only when the
// invalidated queries refetch. Each stat handler takes a list of answers,
// one per call (the last repeats): the second answer is the refetch.

const post = aPost({ id: 5, username: "bob002", description: "Sunset" });

interface Stats {
  liked?: boolean[];
  saved?: boolean[];
  likeCounts?: number[];
  saveCounts?: number[];
}

function nth<T extends boolean | number>(answers: T[]) {
  let call = 0;
  return () => HttpResponse.json(answers[Math.min(call++, answers.length - 1)]);
}

function serveCard({
  liked = [false],
  saved = [false],
  likeCounts = [12],
  saveCounts = [4],
}: Stats = {}) {
  server.use(
    // useNavigateToProfile (usernames are links) and FollowButton
    http.get(api("/users/me"), () =>
      HttpResponse.json(aCurrentUser({ username: "alice001" })),
    ),
    http.get(api("/follows/already-follows/bob002"), () =>
      HttpResponse.json(true),
    ),
    http.get(api("/follows/pending-request/bob002"), () => HttpResponse.json(0)),
    // usePostStats
    http.get(api("/post-likes/post/5/is-liked"), nth(liked)),
    http.get(api("/post-likes/post/5/like-count"), nth(likeCounts)),
    http.get(api("/post-saves/post/5/is-saved"), nth(saved)),
    http.get(api("/post-saves/post/5/save-count"), nth(saveCounts)),
    http.get(api("/comments/post/5/comment-count"), () => HttpResponse.json(3)),
    // the toggles
    http.post(api("/post-likes/post/5"), () => HttpResponse.json(null)),
    http.post(api("/post-saves/post/5"), () => HttpResponse.json(null)),
  );
}

function renderCard() {
  return renderWithProviders(
    <HomePagePostCard post={post} onViewComments={handleViewComments} />,
    { auth: { username: "alice001" } },
  );
}

function handleViewComments() {}

// The toggles a click sent, without the GETs that loads and refetches send
function toggles(recorder: ReturnType<typeof recordRequests>) {
  return recorder.calls.filter((call) => !call.startsWith("GET"));
}

describe("HomePagePostCard", () => {
  // Each value comes from its own endpoint; distinct numbers so a swapped
  // count shows.
  it("shows the liked and saved state and the counts from the API", async () => {
    serveCard({ liked: [true], saved: [false] });

    renderCard();

    expect(await screen.findByText("12")).toBeInTheDocument();
    expect(await screen.findByText("4")).toBeInTheDocument();
    expect(await screen.findByText("3")).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Like" })).toHaveAttribute(
        "aria-pressed",
        "true",
      ),
    );
    expect(screen.getByRole("button", { name: "Save" })).toHaveAttribute(
      "aria-pressed",
      "false",
    );
  });

  // Extended: the like handlers answer twice. The first answers are the
  // initial load (not liked, 12); the second are the refetch the toggle's
  // invalidation triggers (liked, 13). Seeing 13 proves the click both sent
  // the toggle and invalidated this post's like queries.
  it("Like sends one toggle, and the refetched count and state show", async () => {
    // Arrange
    serveCard({ liked: [false, true], likeCounts: [12, 13] });
    const recorder = recordRequests();
    const { user, store } = renderCard();
    expect(await screen.findByText("12")).toBeInTheDocument();

    // Act
    await user.click(screen.getByRole("button", { name: "Like" }));

    // Assert
    expect(await screen.findByText("13")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Like" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(toggles(recorder)).toEqual(["POST /post-likes/post/5"]);
  });

  // Same as Like, for the bookmark: answers 4 then 5 (see above).
  it("Save sends one toggle, and the refetched count and state show", async () => {
    serveCard({ saved: [false, true], saveCounts: [4, 5] });
    const recorder = recordRequests();
    const { user, store } = renderCard();
    expect(await screen.findByText("4")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Save" }));

    expect(await screen.findByText("5")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(toggles(recorder)).toEqual(["POST /post-saves/post/5"]);
  });

  // Extended: usePostActions' guard reads isTogglingPostLike from the last
  // render, so two calls in one render both send (usePostActions.test.ts).
  // This is the UI question: does a real double-click on the heart get two
  // toggles out (like, then instantly unlike)? The response is held, so the
  // first toggle is still in flight when the second click lands. Counted in
  // requests because the guard's job is to *not* send.
  it("a fast double-click on the heart sends one toggle", async () => {
    // Arrange
    serveCard();
    const response = gate();
    server.use(
      http.post(api("/post-likes/post/5"), async () => {
        await response.opened;
        return HttpResponse.json(null);
      }),
    );
    const recorder = recordRequests();
    const { user, store } = renderCard();
    expect(await screen.findByText("12")).toBeInTheDocument();

    // Act
    await user.dblClick(screen.getByRole("button", { name: "Like" }));
    response.open();

    // Assert
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(toggles(recorder)).toEqual(["POST /post-likes/post/5"]);
  });

  // Double-tapping the photo is "like", never "unlike" (the heart is the
  // toggle). The image is found by its src, not only its name: the
  // author's avatar next to it has the same alt text (the description).
  it.each([
    ["likes an unliked post", false, ["POST /post-likes/post/5"]],
    ["does nothing to a liked post", true, []],
  ])("double-clicking the image %s", async (_, isLiked, expected) => {
    // Arrange
    serveCard({ liked: [isLiked] });
    const recorder = recordRequests();
    const { user, store } = renderCard();
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Like" })).toHaveAttribute(
        "aria-pressed",
        String(isLiked),
      ),
    );
    const image = screen
      .getAllByRole("img", { name: "Sunset" })
      .find((img) => img.getAttribute("src") === post.imageUrl)!;

    // Act
    await user.dblClick(image);

    // Assert
    await waitFor(() => expect(isSettled(store)).toBe(true));
    expect(toggles(recorder)).toEqual(expected);
  });
});
