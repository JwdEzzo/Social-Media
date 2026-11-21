package com.instragram.project.dto.security.request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Bean validation only runs at the controller ({@code @Valid}), so the service
 * tests never reach these rules. The minimums match SignUpRequest, so no
 * account that sign-up accepts can be locked out at login.
 */
class LoginRequestValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	private static final String USERNAME = "john_doe1";
	private static final String PASSWORD = "password123";

	// Every violation must be on the broken field
	private static void assertRejectsOnly(LoginRequest request, String field) {
		Set<ConstraintViolation<LoginRequest>> violations = validator.validate(request);
		assertFalse(violations.isEmpty(), "expected a violation on " + field);
		Set<String> fields = violations.stream()
		                               .map(v -> v.getPropertyPath().toString())
		                               .collect(Collectors.toSet());
		assertEquals(Set.of(field), fields, "unexpected violations: " + violations);
	}

	// A normal login must pass validation.
	@Test
	void validRequest_hasNoViolations() {
		assertTrue(validator.validate(new LoginRequest(USERNAME, PASSWORD)).isEmpty());
	}

	// Shortest username sign-up allows must still be able to log in. Catches the
	// login minimum drifting above the sign-up one.
	@Test
	void username_atSignUpMinimum_isAccepted() {
		assertTrue(validator.validate(new LoginRequest("a".repeat(8), PASSWORD)).isEmpty());
	}

	// A blank username must be a 400, not a trip to the authentication manager.
	@Test
	void username_blank() {
		assertRejectsOnly(new LoginRequest("", PASSWORD), "username");
	}

	// A blank password must be a 400 as well.
	@Test
	void password_blank() {
		assertRejectsOnly(new LoginRequest(USERNAME, ""), "password");
	}

	// No account can have a password under 8, so this is rejected without a
	// BCrypt check.
	@Test
	void password_tooShort() {
		assertRejectsOnly(new LoginRequest(USERNAME, "short"), "password");
	}
}
