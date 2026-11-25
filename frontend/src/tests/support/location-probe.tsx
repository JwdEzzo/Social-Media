import { Route, useLocation } from "react-router-dom";

// For hooks that navigate. Instead of mocking useNavigate, the hook runs in a
// real MemoryRouter at START (pass `startAt` to renderHookWithProviders), and
// any navigation away from it lands on the probe, which prints where it
// landed: "at /users/bob002", plus " with {...}" when the navigation carried
// router state. Tests find it with `findByText`, since the probe is test-only
// markup with no role of its own.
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
