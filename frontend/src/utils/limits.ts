// Mirrors backend TextLimits.MAX_TEXT: comments, replies, captions and bios
// are varchar(255) in the DB, and the API rejects longer text with a 400.
export const MAX_TEXT_LENGTH = 255;
