import { API_BASE_URL } from "@/api/config";
import { toApiError, type ApiError } from "@/api/public/baseApi";
import type { LoginRequest } from "@/types/request-types";
import type { LoginResponse } from "@/types/response-types";
import {
  createApi,
  fetchBaseQuery,
  type BaseQueryFn,
  type FetchArgs,
} from "@reduxjs/toolkit/query/react";

export interface AuthState {
  token: string | null;
  username: string | null;
  isAuthenticated: boolean;
}

const rawLoginQuery = fetchBaseQuery({
  baseUrl: `${API_BASE_URL}/users`,
});

// Errors normalised to ApiError like every other endpoint's, so the login form can
// show the server's message (a 429 throttle, a 500) instead of a generic fallback.
// Unlike baseQueryWithReauth, a 401 does not dispatch logout() (see below).
const loginBaseQuery: BaseQueryFn<
  string | FetchArgs,
  unknown,
  ApiError
> = async (args, api, extraOptions) => {
  const result = await rawLoginQuery(args, api, extraOptions);
  return result.error ? { ...result, error: toApiError(result.error) } : result;
};

// Kept outside the shared api (api/api.ts) on purpose: login must not use
// baseQueryWithReauth, because it dispatches logout() on any 401 - which a wrong password is.
// It has no tags or cached data for other endpoints to depend on.
export const authApi = createApi({
  reducerPath: "authApi",
  baseQuery: loginBaseQuery,
  endpoints(builder) {
    return {
      login: builder.mutation<LoginResponse, LoginRequest>({
        query: (credentials) => ({
          url: "/login",
          method: "POST",
          body: credentials,
        }),
      }),
    };
  },
});

export const { useLoginMutation } = authApi;
