/**
 * Every error shape an RTK Query hook can return. A numeric `status` means the backend
 * answered (`data` is its ApiResponse); a string means it didn't, and PARSING_ERROR's
 * `data` is an HTML string. No `status` at all is a SerializedError. Reference only.
 */
export type AppRequestError =
  | { status: number; data: unknown }
  | { status: "FETCH_ERROR"; error: string }
  | { status: "TIMEOUT_ERROR"; error: string }
  | {
      status: "PARSING_ERROR";
      originalStatus: number;
      data: string;
      error: string;
    }
  | { status: "CUSTOM_ERROR"; error: string }
  | { name?: string; message?: string; stack?: string; code?: string };
