package com.instragram.project.dto.comment.request;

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
class WriteCommentRequestValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	@Test
	void contentAndPostId_present_hasNoViolations() {
		assertTrue(validator.validate(new WriteCommentRequest("nice", 10L)).isEmpty());
	}

	// Whitespace-only comments would show up as empty rows under a post;
	// @NotEmpty or @NotNull would let "   " through.
	@Test
	void content_blank() {
		assertOnlyViolationOn(new WriteCommentRequest("   ", 10L), "content");
	}

	// Without @NotNull a missing postId reaches postRepository.findById(null),
	// which Spring Data rejects with an exception only the catch-all handler
	// knows, so the client gets a 500 instead of a 400 naming the field.
	@Test
	void postId_missing() {
		assertOnlyViolationOn(new WriteCommentRequest("nice", null), "postId");
	}

	private static void assertOnlyViolationOn(WriteCommentRequest request, String field) {
		Set<ConstraintViolation<WriteCommentRequest>> violations = validator.validate(request);
		assertEquals(1, violations.size(), "unexpected violations: " + violations);
		assertEquals(field, violations.iterator().next().getPropertyPath().toString());
	}
}
