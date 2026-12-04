import { clsx, type ClassValue } from "clsx";
import { twMerge } from "tailwind-merge";
import type { FieldValues, Path, UseFormReturn } from "react-hook-form";
import type { ApiError } from "@/api/public/baseApi";

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs));
}

/**
 * The text to show for a rejected `.unwrap()`, for example in a toast.
 * baseQueryWithReauth already normalized it to an `ApiError`, so `message` is either the
 * backend's own message or the "Cannot connect to server" text. Anything else gets `fallback`.
 */
export function getErrorMessage(
  error: unknown,
  fallback = "Something went wrong.",
): string {
  const message = (error as Partial<ApiError> | null | undefined)?.message;
  return typeof message === "string" && message.trim() !== ""
    ? message
    : fallback;
}

/**
 * Puts each field error from a failed `.unwrap()` under its input. Errors for fields the
 * form doesn't register (e.g. `_form`), or a failure with no field errors at all, become
 * the `root.server` banner.
 *
 * @param error      the rejected value from an RTK Query `.unwrap()`, already shaped as an `ApiError`.
 * @param form       the form's `useForm()` return; errors go on its fields and on `root.server`.
 * @param fieldNames the names the form actually registers; anything outside this goes to the banner.
 */
export function applyServerErrors<T extends FieldValues>(
  error: unknown,
  form: UseFormReturn<T>,
  fieldNames: readonly string[],
) {
  const { message = "Something went wrong.", fieldErrors = {} } =
    error as Partial<ApiError>;
  const leftover: string[] = [];

  for (const [field, msgs] of Object.entries(fieldErrors)) {
    if (fieldNames.includes(field)) {
      form.setError(field as Path<T>, { message: msgs.join(" ") });
    } else {
      leftover.push(...msgs);
    }
  }

  // Show a banner if some messages had no matching input, or if there were no field errors at all.
  if (leftover.length > 0 || Object.keys(fieldErrors).length === 0) {
    form.setError("root.server", { message: leftover.join(" ") || message });
  }
}
