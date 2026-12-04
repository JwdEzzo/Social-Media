// A promise the test opens by hand: an msw handler that awaits `opened`
// holds its response until `open()`, so the test can check the in-flight
// state (an isToggling flag, a pending row) first.
export function gate() {
  let open!: () => void;
  const opened = new Promise<void>((resolve) => {
    open = resolve;
  });
  return { opened, open };
}
