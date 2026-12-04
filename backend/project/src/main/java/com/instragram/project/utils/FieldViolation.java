package com.instragram.project.utils;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * The error message for one request field.
 * <p>
 * {@code String} field <br>
 * {@code String} message
 */
@NoArgsConstructor
@AllArgsConstructor
@Setter
@Getter
public class FieldViolation {
	private String field;
	private String message;
}
