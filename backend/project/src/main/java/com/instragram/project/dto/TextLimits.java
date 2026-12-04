package com.instragram.project.dto;

/**
 * Length limits for user-written text. They match the varchar(255) DB columns,
 * so too-long text is a 400 from validation, not a 500 from Postgres. Mirrored
 * in the frontend's src/utils/limits.ts.
 */
public final class TextLimits {

	public static final int MAX_TEXT = 255;

	private TextLimits() {
	}
}
