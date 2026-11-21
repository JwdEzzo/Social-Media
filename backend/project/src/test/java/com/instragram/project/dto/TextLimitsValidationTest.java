package com.instragram.project.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.instragram.project.dto.comment.request.EditCommentRequest;
import com.instragram.project.dto.comment.request.WriteCommentRequest;
import com.instragram.project.dto.post.request.EditPostWithUploadRequest;
import com.instragram.project.dto.reply.request.EditReplyRequest;
import com.instragram.project.dto.reply.request.WriteReplyRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

/**
 * B9: the DB columns are varchar(255). Longer text must be a 400 from
 * validation, not a 500 from Postgres.
 */
class TextLimitsValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
	private static final String OK = "a".repeat(255);
	private static final String TOO_LONG = "a".repeat(256);

	private static void assertRejectsOnly(Object tooLong, Object ok, String field) {
		var violations = validator.validate(tooLong);
		assertEquals(1, violations.size(), "expected one violation: " + violations);
		assertEquals(field, violations.iterator().next().getPropertyPath().toString());
		assertTrue(validator.validate(ok).isEmpty(), "255 characters must be accepted");
	}

	@Test
	void writeComment() {
		assertRejectsOnly(new WriteCommentRequest(TOO_LONG, 1L), new WriteCommentRequest(OK, 1L), "content");
	}

	@Test
	void editComment() {
		assertRejectsOnly(new EditCommentRequest(TOO_LONG), new EditCommentRequest(OK), "content");
	}

	@Test
	void writeReply() {
		assertRejectsOnly(new WriteReplyRequest(TOO_LONG, 1L), new WriteReplyRequest(OK, 1L), "content");
	}

	@Test
	void editReply() {
		assertRejectsOnly(new EditReplyRequest(TOO_LONG), new EditReplyRequest(OK), "content");
	}

	@Test
	void editPostDescription() {
		assertRejectsOnly(new EditPostWithUploadRequest(TOO_LONG, null), new EditPostWithUploadRequest(OK, null),
		      "description");
	}
}
