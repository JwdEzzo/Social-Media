package com.instragram.project.dto.user.request;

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
 * otherwise valid request. Every field but oldPassword is optional:
 * {@code null} means "leave unchanged".
 */
class UpdateCredentialsRequestValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	private static final String OLD = "whatever1";

	// Every violation must be on the broken field, so a typo in another fixture
	// can't make the test pass for the wrong reason
	private static void assertRejectsOnly(UpdateCredentialsRequest request, String field) {
		Set<ConstraintViolation<UpdateCredentialsRequest>> violations = validator.validate(request);
		assertFalse(violations.isEmpty(), "expected a violation on " + field);
		Set<String> fields = violations.stream()
		                               .map(v -> v.getPropertyPath().toString())
		                               .collect(Collectors.toSet());
		assertEquals(Set.of(field), fields, "unexpected violations: " + violations);
	}

	// Sending only the old password must pass. If a rule stopped treating null
	// as valid, every partial update (e.g. email only) would be a 400.
	@Test
	void onlyOldPassword_hasNoViolations() {
		assertTrue(validator.validate(new UpdateCredentialsRequest(null, null, OLD, null)).isEmpty());
	}

	// All three changes at once, each a valid sign-up value, must pass.
	@Test
	void everyFieldValid_hasNoViolations() {
		assertTrue(validator.validate(new UpdateCredentialsRequest("new@email.com", "john_doe2", OLD, "newpass123"))
		                    .isEmpty());
	}

	// Without the old password the service can't prove who is asking.
	@Test
	void oldPassword_blank() {
		assertRejectsOnly(new UpdateCredentialsRequest("new@email.com", null, " ", null), "oldPassword");
	}

	// The old password has no length rule on purpose: whether it is right is the
	// service's call. A @Size here would answer "too short" to a wrong password.
	@Test
	void oldPassword_short_isAccepted() {
		assertTrue(validator.validate(new UpdateCredentialsRequest(null, null, "abc", null)).isEmpty());
	}

	// A new email must follow the sign-up rules.
	@Test
	void email_invalidFormat() {
		assertRejectsOnly(new UpdateCredentialsRequest("not-an-email", null, OLD, null), "email");
	}

	// A new username must follow the sign-up length rule.
	@Test
	void username_tooShort() {
		assertRejectsOnly(new UpdateCredentialsRequest(null, "john", OLD, null), "username");
	}

	// A new username must follow the sign-up character rule.
	@Test
	void username_illegalCharacters() {
		assertRejectsOnly(new UpdateCredentialsRequest(null, "john doe!", OLD, null), "username");
	}

	// "" is not "unchanged": @Size rejects it. Clients must leave unchanged
	// fields out (EditCredentials.tsx sends undefined), not send empty strings.
	@Test
	void username_empty_isRejected() {
		assertRejectsOnly(new UpdateCredentialsRequest(null, "", OLD, null), "username");
	}

	// A new password must follow the sign-up minimum.
	@Test
	void newPassword_tooShort() {
		assertRejectsOnly(new UpdateCredentialsRequest(null, null, OLD, "short"), "newPassword");
	}

	// A new password must follow the sign-up maximum.
	@Test
	void newPassword_tooLong() {
		assertRejectsOnly(new UpdateCredentialsRequest(null, null, OLD, "a".repeat(21)), "newPassword");
	}
}
