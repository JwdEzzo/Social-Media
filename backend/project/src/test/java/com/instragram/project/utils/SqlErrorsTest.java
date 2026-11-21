package com.instragram.project.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * The services decide "already taken" vs "real error" from these answers, and
 * their tests fake the exceptions in the shape this class expects. These tests
 * pin that shape down against the real code.
 */
class SqlErrorsTest {

	private static DataIntegrityViolationException wrapping(String sqlState) {
		return new DataIntegrityViolationException("failed", new SQLException("driver message", sqlState));
	}

	// The common case: Spring wraps the driver's SQLException directly.
	@Test
	void isUniqueViolation_true_forState23505() {
		assertTrue(SqlErrors.isUniqueViolation(wrapping("23505")));
	}

	// Hibernate adds its own layer between Spring and the driver. The state must
	// be read from the innermost cause, not the first one.
	@Test
	void isUniqueViolation_readsMostSpecificCause_whenNestedDeeper() {
		// Arrange: stands in for Hibernate's ConstraintViolationException layer
		RuntimeException hibernateLayer = new RuntimeException("could not execute statement",
		      new SQLException("duplicate key", "23505"));
		DataIntegrityViolationException e = new DataIntegrityViolationException("failed", hibernateLayer);

		// Act + Assert
		assertTrue(SqlErrors.isUniqueViolation(e));
		assertEquals("23505", SqlErrors.sqlState(e));
	}

	// A foreign key error must not count as a unique violation, or the services
	// would answer "already taken" for a missing parent row.
	@Test
	void isUniqueViolation_false_forForeignKeyState() {
		assertFalse(SqlErrors.isUniqueViolation(wrapping("23503")));
	}

	// The foreign key check is the mirror image of the unique one.
	@Test
	void isForeignKeyViolation_true_forState23503_andFalseFor23505() {
		assertTrue(SqlErrors.isForeignKeyViolation(wrapping("23503")));
		assertFalse(SqlErrors.isForeignKeyViolation(wrapping("23505")));
	}

	// No SQLException anywhere in the chain must give null and false, not a
	// ClassCastException from assuming the cause is one.
	@Test
	void sqlState_null_whenNoSqlExceptionInChain() {
		// Arrange
		DataIntegrityViolationException e = new DataIntegrityViolationException("no driver cause");

		// Act + Assert
		assertNull(SqlErrors.sqlState(e));
		assertFalse(SqlErrors.isUniqueViolation(e));
		assertFalse(SqlErrors.isForeignKeyViolation(e));
	}
}
