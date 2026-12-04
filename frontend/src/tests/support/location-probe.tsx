import { Route, useLocation } from "react-router-dom";

// For hooks that navigate: the hook runs in a real MemoryRouter at START, and
// a navigation lands on the probe, which prints "at /users/bob002" (plus "
// with {...}" for router state). Find it by text.
export const START = "/start";

export const startAt = {
  route: START,
  path: START,
  routes: <Route path="*" element={<LocationProbe />} />,
};

function LocationProbe() {
  const { pathname, state } = useLocation();
  const withState = state ? ` with ${JSON.stringify(state)}` : "";
  return <p>{`at ${pathname}${withState}`}</p>;
}
