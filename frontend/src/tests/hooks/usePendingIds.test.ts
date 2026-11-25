// @vitest-environment jsdom
import { describe, expect, it, vi } from "vitest";
import { act, renderHook } from "@testing-library/react";
import { usePendingIds } from "@/hooks/usePendingIds";

// The tasks here are plain promises the test settles by hand, standing for
// the accept / decline / cancel requests the follow-request cards run
// through this hook. The hook never sees the request itself, only the task,
// so counting task calls is counting requests.
function deferredTask() {
  let resolve!: () => void;
  let reject!: (error: Error) => void;
  const promise = new Promise<void>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { task: vi.fn(() => promise), resolve, reject };
}

describe("usePendingIds", () => {
  // The B25 guard. Both calls happen in the same render, before the pending
  // state can disable the button, which is why the hook guards with a ref:
  // a guard on the rendered state would let both through. Counted in calls,
  // because the guard's whole job is to not send the second.
  it("ignores a second run for an id that is still running", async () => {
    // Arrange
    const { result } = renderHook(() => usePendingIds<number>());
    const first = deferredTask();
    const second = deferredTask();

    // Act: a double-click, both calls on the same render's run
    let done!: Promise<unknown>;
    act(() => {
      done = result.current.run(3, first.task);
      void result.current.run(3, second.task);
    });

    // Assert
    expect(first.task).toHaveBeenCalledOnce();
    expect(second.task).not.toHaveBeenCalled();
    expect(result.current.isPending(3)).toBe(true);
    await act(async () => {
      first.resolve();
      await done;
    });
  });

  // Each row has its own id: accepting bob's request must not block
  // declining carol's, or disable her buttons.
  it("runs a different id at the same time and marks only that row", () => {
    const { result } = renderHook(() => usePendingIds<number>());
    const bob = deferredTask();

    act(() => {
      void result.current.run(3, bob.task);
    });

    expect(result.current.isPending(3)).toBe(true);
    expect(result.current.isPending(4)).toBe(false);
    const carol = deferredTask();
    act(() => {
      void result.current.run(4, carol.task);
    });
    expect(carol.task).toHaveBeenCalledOnce();
  });

  // A row stuck as pending would stay disabled until a reload, after a
  // success and, more easily missed, after a failure. The failure still
  // reaches the caller (run rejects), so it can show an error.
  it.each([
    ["succeeds", (t: ReturnType<typeof deferredTask>) => t.resolve()],
    [
      "fails",
      (t: ReturnType<typeof deferredTask>) => t.reject(new Error("409")),
    ],
  ])("releases the id after the task %s", async (outcome, settle) => {
    // Arrange
    const { result } = renderHook(() => usePendingIds<number>());
    const first = deferredTask();
    let done!: Promise<unknown>;
    act(() => {
      done = result.current.run(3, first.task);
    });

    // Act
    await act(async () => {
      settle(first);
      await done.catch(() => {});
    });

    // Assert
    if (outcome === "fails") await expect(done).rejects.toThrow("409");
    expect(result.current.isPending(3)).toBe(false);
    const again = deferredTask();
    act(() => {
      void result.current.run(3, again.task);
    });
    expect(again.task).toHaveBeenCalledOnce();
  });
});
