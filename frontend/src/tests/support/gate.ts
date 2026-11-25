// A promise the test opens by hand. An msw handler that awaits `opened`
// holds its response until the test calls `open()`, so the test can look at
// the "request in flight" state (an isToggling flag, a pending row) before
// the response lands:
//
//   const response = gate();
//   server.use(http.post(api("/x"), async () => {
//     await response.opened;
//     return HttpResponse.json(null);
//   }));
export function gate() {
  let open!: () => void;
  const opened = new Promise<void>((resolve) => {
    open = resolve;
  });
  return { opened, open };
}
