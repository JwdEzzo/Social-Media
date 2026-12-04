package com.instragram.project.exception;

import com.instragram.project.utils.FieldViolation;
import java.util.List;

/**
 * A request collides with several existing resources at once, e.g. a sign-up
 * whose username and email are both taken. Each one is reported in
 * {@link #getViolations()}. Answers 409.
 */
public class ConflictException extends BaseException {

	private final List<FieldViolation> violations;

	public ConflictException(String summary, List<FieldViolation> violations) {
		super(summary);
		this.violations = List.copyOf(violations);
	}

	public List<FieldViolation> getViolations() {
		return violations;
	}
}
