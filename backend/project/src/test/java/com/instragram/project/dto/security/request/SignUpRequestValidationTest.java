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
 * tests never reach these rules. Each test breaks exactly one field of an
 * otherwise valid request.
 */
class SignUpRequestValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	private static final String EMAIL = "john@email.com";
	private static final String USERNAME = "john_doe1";
	private static final String PASSWORD = "password123";

	// Every violation must be on the broken field, so a typo in another fixture
	// can't make the test pass for the wrong reason
	private static void assertRejectsOnly(SignUpRequest request, String field) {
		Set<ConstraintViolation<SignUpRequest>> violations = validator.validate(request);
		assertFalse(violations.isEmpty(), "expected a violation on " + field);
		Set<String> fields = violations.stream()
		                               .map(v -> v.getPropertyPath().toString())
		                               .collect(Collectors.toSet());
		assertEquals(Set.of(field), fields, "unexpected violations: " + violations);
	}

	@Test
	void validRequest_hasNoViolations() {
		assertTrue(validator.validate(new SignUpRequest(EMAIL, USERNAME, PASSWORD)).isEmpty());
	}

	@Test
	void username_tooShort() {
		assertRejectsOnly(new SignUpRequest(EMAIL, "john", PASSWORD), "username");
	}

	@Test
	void username_tooLong() {
		assertRejectsOnly(new SignUpRequest(EMAIL, "a".repeat(21), PASSWORD), "username");
	}

	@Test
	void username_illegalCharacters() {
		assertRejectsOnly(new SignUpRequest(EMAIL, "john doe!", PASSWORD), "username");
	}

	@Test
	void email_invalidFormat() {
		assertRejectsOnly(new SignUpRequest("not-an-email", USERNAME, PASSWORD), "email");
	}

	@Test
	void email_blank() {
		// @Email accepts "", so this one is caught by @NotBlank alone
		assertRejectsOnly(new SignUpRequest("", USERNAME, PASSWORD), "email");
	}

	@Test
	void password_blank() {
		assertRejectsOnly(new SignUpRequest(EMAIL, USERNAME, ""), "password");
	}

	@Test
	void password_tooLong() {
		assertRejectsOnly(new SignUpRequest(EMAIL, USERNAME, "a".repeat(21)), "password");
	}
}
