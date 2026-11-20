import type { ApiError } from "@/api/public/baseApi";
import { getErrorMessage } from "@/utils/errors";

export const INVALID_CREDENTIALS_MESSAGE =
  "Invalid username or password. Please try again.";

/**
 * Where a failed login's message goes. Only a 401 means the credentials were wrong,
 * so only that one goes under the password. Anything else (the backend is down, the
 * 429 login throttle, a 500) shows the server's own message in the form's banner,
 * instead of telling the user their password is wrong.
 */
export function describeLoginError(error: unknown): {
  target: "password" | "root.server";
  message: string;
} {
  if ((error as Partial<ApiError> | null | undefined)?.status === 401) {
    return { target: "password", message: INVALID_CREDENTIALS_MESSAGE };
  }
  return {
    target: "root.server",
    message: getErrorMessage(error, "Couldn't log in. Please try again."),
  };
}
