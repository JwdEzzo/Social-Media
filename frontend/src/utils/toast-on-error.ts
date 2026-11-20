import { toast } from "sonner";
import { getErrorMessage } from "./errors";

/**
 * Awaits a mutation's `.unwrap()` and, if it fails, shows `title` as an error
 * toast with the server's message underneath. Never throws.
 *
 * @example
 * const ok = await toastOnError(cancelRequest(args).unwrap(), "Couldn't cancel the request.");
 *
 * @returns true if the request succeeded, false if it failed (and was toasted)
 */
export async function toastOnError(
  request: Promise<unknown>,
  title: string,
): Promise<boolean> {
  try {
    await request;
    return true;
  } catch (error) {
    toast.error(title, { description: getErrorMessage(error) });
    return false;
  }
}
