package com.instragram.project.dto.search.request;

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
class CreateSearchRequestValidationTest {

	private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	private static CreateSearchRequest request(String term) {
		CreateSearchRequest request = new CreateSearchRequest();
		request.setSearchTerm(term);
		return request;
	}

	private static ConstraintViolation<CreateSearchRequest> onlyViolation(String term) {
		Set<ConstraintViolation<CreateSearchRequest>> violations = validator.validate(request(term));
		assertEquals(1, violations.size(), "unexpected violations: " + violations);
		ConstraintViolation<CreateSearchRequest> violation = violations.iterator().next();
		assertEquals("searchTerm", violation.getPropertyPath().toString());
		return violation;
	}

	// 150 is the column length, so the longest valid term must still fit.
	@Test
	void searchTerm_atLimit_hasNoViolations() {
		assertTrue(validator.validate(request("a".repeat(150))).isEmpty());
	}

	// One past the column length would otherwise reach the database and fail
	// there as a 500 instead of a 400.
	@Test
	void searchTerm_tooLong() {
		ConstraintViolation<CreateSearchRequest> violation = onlyViolation("a".repeat(151));
		assertEquals("Search term must be at most 150 characters.", violation.getMessage());
	}

	// createSearch calls trim() on the term, so a missing one must be stopped
	// here or it's a NullPointerException.
	@Test
	void searchTerm_null() {
		onlyViolation(null);
	}

	// A blank term trims to "" and would be stored as an empty recent search.
	@Test
	void searchTerm_blank() {
		onlyViolation("   ");
	}
}
