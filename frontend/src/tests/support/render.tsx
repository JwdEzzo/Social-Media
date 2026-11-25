import type { ReactElement, ReactNode } from "react";
import { configureStore } from "@reduxjs/toolkit";
import { Provider } from "react-redux";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { render, renderHook } from "@testing-library/react";
import { userEvent } from "@testing-library/user-event";
import { api } from "@/api/api";
import { authApi } from "@/api/auth/authApi";
import authReducer from "@/auth/authSlice";
import viewPostModalReducer from "@/slices/viewPostSlice";
import { replyModeSlice } from "@/slices/replyModeSlice";
import { editModeSlice } from "@/slices/editModeSlice";

// A fresh store per test, with the app's real reducers and API middleware, so
// components and hooks run against the real api slice (answered by msw).
//
// ITS REDUCER LIST MUST MATCH `appReducer` IN src/store/store.ts. A slice
// added to the app store and missing here makes a component under test read
// `undefined` from it.
//
// It leaves out store.ts's logout wiring (the root reducer reset and
// resetApisOnLogout): the logout reset is tested on the real store singleton,
// in its own file. Here, logout only clears the auth slice.
export function makeTestStore({ auth }: { auth?: { username: string } } = {}) {
  return configureStore({
    reducer: {
      auth: authReducer,
      viewPostModal: viewPostModalReducer,
      replyModeSlice: replyModeSlice.reducer,
      editModeSlice: editModeSlice.reducer,
      [api.reducerPath]: api.reducer,
      [authApi.reducerPath]: authApi.reducer,
    },
    // The auth slice reads localStorage at import; a preloaded state keeps a
    // test's viewer independent of whatever storage holds.
    preloadedState: {
      auth: auth
        ? { token: "token", username: auth.username, isAuthenticated: true }
        : { token: null, username: null, isAuthenticated: false },
    },
    middleware: (getDefault) =>
      getDefault().concat(api.middleware, authApi.middleware),
  });
}

export type TestStore = ReturnType<typeof makeTestStore>;

export interface ProvidersOptions {
  // The URL the MemoryRouter starts at. Defaults to "/".
  route?: string;
  // A route pattern such as "/users/:username": the UI is rendered as that
  // route's element, so useParams works.
  path?: string;
  // The logged-in viewer (token "token"). Omit for a logged-out visitor.
  auth?: { username: string };
  // Extra routes next to `path`, e.g. a probe that prints where a navigation
  // landed.
  routes?: ReactNode;
}

// The Provider + MemoryRouter (+ Routes) wrapper, shared by render and renderHook.
export function makeWrapper(store: TestStore, options: ProvidersOptions = {}) {
  const { route = "/", path, routes } = options;
  return function Wrapper({ children }: { children: ReactNode }) {
    return (
      <Provider store={store}>
        <MemoryRouter initialEntries={[route]}>
          {path || routes ? (
            <Routes>
              <Route path={path ?? "*"} element={children} />
              {routes}
            </Routes>
          ) : (
            children
          )}
        </MemoryRouter>
      </Provider>
    );
  };
}

export function renderWithProviders(
  ui: ReactElement,
  options: ProvidersOptions = {},
) {
  const store = makeTestStore({ auth: options.auth });
  const user = userEvent.setup();
  const result = render(ui, { wrapper: makeWrapper(store, options) });
  return { ...result, store, user };
}

export function renderHookWithProviders<Result>(
  hook: () => Result,
  options: ProvidersOptions = {},
) {
  const store = makeTestStore({ auth: options.auth });
  const result = renderHook(hook, { wrapper: makeWrapper(store, options) });
  return { ...result, store };
}
