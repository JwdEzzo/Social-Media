// An in-memory localStorage for tests that run in node, which has none
// without a flag. Install it with vi.stubGlobal("localStorage", memoryStorage())
// and remove it with vi.unstubAllGlobals(). The auth slice's logout and
// setCredentials reducers write to localStorage, so any node test that can
// dispatch them (a 401 on a request with a token, for one) needs it.
export function memoryStorage(initial: Record<string, string> = {}) {
  const items = new Map(Object.entries(initial));
  return {
    getItem: (key: string) => items.get(key) ?? null,
    setItem: (key: string, value: string) => {
      items.set(key, String(value));
    },
    removeItem: (key: string) => {
      items.delete(key);
    },
    clear: () => items.clear(),
    get length() {
      return items.size;
    },
    key: (index: number) => [...items.keys()][index] ?? null,
  };
}
