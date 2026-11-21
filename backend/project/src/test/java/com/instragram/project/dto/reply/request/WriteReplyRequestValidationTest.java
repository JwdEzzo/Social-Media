package com.instragram.project.dto.reply.request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Bean validation only runs at the controller ({@code @Valid}), so the service
 * tests never reach these rules. The 255-character limit is tested in
 * {@code TextLimitsValidationTest}.
 */
class WriteReplyRequestValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	@Test
	void contentAndCommentId_present_hasNoViolations() {
		assertTrue(validator.validate(new WriteReplyRequest("thanks", 50L)).isEmpty());
	}

	// Whitespace-only replies would show up as empty rows under a comment;
	// @NotEmpty or @NotNull would let "   " through.
	@Test
	void content_blank() {
		assertOnlyViolationOn(new WriteReplyRequest("   ", 50L), "content");
	}

	// Without @NotNull a missing commentId reaches the service's null guard and
	// comes back as a 404 "Comment with id null was not found." instead of a
	// 400 naming the field.
	@Test
	void commentId_missing() {
		assertOnlyViolationOn(new WriteReplyRequest("thanks", null), "commentId");
	}

	private static void assertOnlyViolationOn(WriteReplyRequest request, String field) {
		Set<ConstraintViolation<WriteReplyRequest>> violations = validator.validate(request);
		assertEquals(1, violations.size(), "unexpected violations: " + violations);
		assertEquals(field, violations.iterator().next().getPropertyPath().toString());
	}
}
