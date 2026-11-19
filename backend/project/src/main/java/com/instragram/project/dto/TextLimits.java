package com.instragram.project.dto;

/**
 * Length limits for user-written text. They match the DB columns
 * (comment.content, comment_reply.content, posts.description,
 * app_users.bio_text are all varchar(255)), so too-long text is a 400 from
 * validation instead of a 500 from Postgres. The frontend mirrors this in
 * src/utils/limits.ts.
 */
public final class TextLimits {

	public static final int MAX_TEXT = 255;

	private TextLimits() {
	}
}
