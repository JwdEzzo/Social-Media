import { useGetCurrentUserQuery } from "@/api/users/userApi";
import { useAuth } from "@/auth/useAuth";
import { skipToken } from "@reduxjs/toolkit/query/react";

/**
 * The logged-in user's own account (GET /users/me, so it includes the email). Use it
 * instead of pairing useAuth with a user query; RTK Query sends one request for all callers.
 *  - loggedInUser: undefined until loaded, or when nobody is logged in
 *  - isMe: whether a username belongs to the logged-in user
 *  - isLoading / isError / refetch: from the underlying query
 */
export function useCurrentUser() {
  const { username: loggedInUsername } = useAuth();

  // skipToken skips the request while logged out. The username only keys the cache;
  // the server works out who "me" is from the token.
  const { data: loggedInUser, ...query } = useGetCurrentUserQuery(
    loggedInUsername ?? skipToken,
  );

  function isMe(username: string | undefined): boolean {
    if (!loggedInUsername) {
      return false;
    }
    if (username === loggedInUsername) {
      return true;
    }
    return false;
  }

  return { loggedInUser, loggedInUsername, isMe, ...query };
}
