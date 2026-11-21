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
class EditCommentRequestValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	@Test
	void content_present_hasNoViolations() {
		assertTrue(validator.validate(new EditCommentRequest("edited")).isEmpty());
	}

	// editComment copies the content straight onto the entity, so without this
	// an edit could blank out an existing comment.
	@Test
	void content_blank() {
		Set<ConstraintViolation<EditCommentRequest>> violations = validator.validate(new EditCommentRequest(" "));
		assertEquals(1, violations.size(), "unexpected violations: " + violations);
		assertEquals("content", violations.iterator().next().getPropertyPath().toString());
	}
}
