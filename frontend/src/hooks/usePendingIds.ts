import { useCallback, useRef, useState } from "react";

/**
 * Tracks which rows of a list have a request in flight, so each row can disable
 * its own buttons. A mutation hook's `isLoading` can't do this: one hook is
 * shared by every row and only knows about its latest call.
 *
 * `run(id, task)` ignores a second call for an id that is still running, so a
 * double-click sends one request even before the disabled state renders.
 */
export function usePendingIds<K>() {
  // The ref is the guard (read synchronously); the state only triggers re-renders
  const pendingRef = useRef(new Set<K>());
  const [pending, setPending] = useState<ReadonlySet<K>>(() => new Set());

  const run = useCallback(async (id: K, task: () => Promise<unknown>) => {
    if (pendingRef.current.has(id)) return;
    pendingRef.current.add(id);
    setPending(new Set(pendingRef.current));
    try {
      await task();
    } finally {
      pendingRef.current.delete(id);
      setPending(new Set(pendingRef.current));
    }
  }, []);

  const isPending = useCallback((id: K) => pending.has(id), [pending]);

  return { run, isPending };
}
