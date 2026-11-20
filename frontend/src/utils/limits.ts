// Mirrors backend TextLimits.MAX_TEXT: comments, replies, captions and bios
// are varchar(255) in the DB, and the API rejects longer text with a 400.
export const MAX_TEXT_LENGTH = 255;

// Mirrors backend spring.servlet.multipart.max-file-size=5MB. Spring's MB is
// 1024 * 1024 bytes, and the API rejects anything larger with a 413.
export const MAX_IMAGE_BYTES = 5 * 1024 * 1024;
export const IMAGE_TOO_LARGE_MESSAGE = "Image must be 5 MB or smaller.";

// Checked when a file is picked or dropped, so the user hears about it before
// waiting on an upload the server will refuse
export function isImageTooLarge(file: Pick<File, "size">): boolean {
  return file.size > MAX_IMAGE_BYTES;
}
