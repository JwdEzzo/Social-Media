package com.instragram.project.utils;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * The error body of every failed request, built only by GlobalExceptionHandler.
 * Successes aren't wrapped; {@code errors} is the per-field detail HTTP can't carry.
 * <p>
 * {@code boolean} success - always false <br>
 * {@code int} status - mirrors the HTTP status <br>
 * {@code String} message - omitted when the detail is entirely per-field <br>
 * {@code Map<String, List<String>>} errors - keyed by field; {@code _form} for
 * the rest <br>
 * {@code T} data - unused on this path, kept so the type stays generic
 */
@Getter
@Setter
@NoArgsConstructor
public class ApiResponse<T> {
	private boolean success;
	private int status;
	private T data;

	/** NON_EMPTY, so a null message drops out instead of {@code "message": null}. */
	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	private String message;

	@JsonInclude(JsonInclude.Include.NON_EMPTY)
	private Map<String, List<String>> errors;

	public static <T> ApiResponse<T> error(int status, String message) {
		ApiResponse<T> res = new ApiResponse<>();
		res.success = false;
		res.status = status;
		res.message = message;
		return res;
	}

	/** Per-field errors; used by both validation (400) and sign-up conflicts (409). */
	public static <T> ApiResponse<T> withErrors(int status, String message, Map<String, List<String>> errors) {
		ApiResponse<T> res = error(status, message);
		res.errors = errors;
		return res;
	}

	public static <T> ApiResponse<T> validationError(String message, Map<String, List<String>> errors) {
		return withErrors(400, message, errors);
	}
}