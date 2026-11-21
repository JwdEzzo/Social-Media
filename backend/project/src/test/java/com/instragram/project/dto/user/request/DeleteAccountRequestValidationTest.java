package com.instragram.project.dto.user.request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Bean validation only runs at the controller ({@code @Valid}), so the service
 * tests never reach these rules.
 */
class DeleteAccountRequestValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	// Any non-blank password passes; whether it is right is the service's call.
	@Test
	void password_present_hasNoViolations() {
		assertTrue(validator.validate(new DeleteAccountRequest("x")).isEmpty());
	}

	// A blank password must be a 400 here, not reach encoder.matches and come
	// back as a 403 that reads like "wrong password".
	@Test
	void password_blank() {
		Set<ConstraintViolation<DeleteAccountRequest>> violations = validator.validate(new DeleteAccountRequest(" "));
		assertEquals(1, violations.size(), "unexpected violations: " + violations);
		assertEquals("password", violations.iterator().next().getPropertyPath().toString());
	}
}
