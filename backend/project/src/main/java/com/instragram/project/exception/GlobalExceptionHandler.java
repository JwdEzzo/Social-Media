package com.instragram.project.exception;

import com.instragram.project.utils.ApiResponse;
import com.instragram.project.utils.FieldViolation;
import com.instragram.project.utils.SqlErrors;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.extern.log4j.Log4j2;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
@Log4j2
public class GlobalExceptionHandler {

	// The per-file upload limit, read from config so the 413 message never drifts
	// from what is actually enforced
	private final DataSize maxFileSize;

	public GlobalExceptionHandler(@Value("${spring.servlet.multipart.max-file-size}") DataSize maxFileSize) {
		this.maxFileSize = maxFileSize;
	}

	/**
	 * The Client hits an endpoint to get a user. <br>
	 * User doesn't exist in the database <br>
	 * Throws a NotFoundException <br>
	 * {@code 404} - client error.
	 */
	@ExceptionHandler(NotFoundException.class)
	public ResponseEntity<ApiResponse<Void>> handleNotFound(NotFoundException ex) {
		String msg = ex.getMessage();
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, msg));
	}

	/**
	 * The Client hits an endpoint to create a user. <br>
	 * User already exists in the database <br>
	 * Throws a AlreadyExistsException <br>
	 * {@code 409} - client error.
	 */
	@ExceptionHandler(AlreadyExistsException.class)
	public ResponseEntity<ApiResponse<Void>> handleAlreadyExists(AlreadyExistsException ex) {
		String msg = ex.getMessage();
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(409, msg));
	}

	/**
	 * The Client hits an endpoint whose request collides with more than one
	 * existing resource. <br>
	 * Example: User signs up with a username and an email that are both taken <br>
	 * Throws a ConflictException <br>
	 * {@code 409} - client error.
	 */
	@ExceptionHandler(ConflictException.class)
	public ResponseEntity<ApiResponse<Void>> handleConflict(ConflictException ex) {
		// Step 1: Initialize the errors map to collect field-specific violations.
		Map<String, List<String>> errors = new LinkedHashMap<>();

		// Step 2: Populate the errors map with field-specific violations.
		for (FieldViolation violation : ex.getViolations()) {
			List<String> messages = errors.computeIfAbsent(violation.getField(), field -> new ArrayList<>());
			messages.add(violation.getMessage());
		}

		// Step 3: Log the warning and return the response.
		log.warn("Conflict [{}] on: {}", ex.getMessage(), errors.keySet());

		return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.withErrors(409, ex.getMessage(), errors));
	}

	/**
	 * The Client hits an endpoint with values that cannot be acted on. <br>
	 * Re-submitting the current email, username or password as a change <br>
	 * Throws a BadRequestException <br>
	 * {@code 400} - client error.
	 */
	@ExceptionHandler(BadRequestException.class)
	public ResponseEntity<ApiResponse<Void>> handleBadRequest(BadRequestException ex) {
		String msg = ex.getMessage();
		if (ex.getField() != null) {
			Map<String, List<String>> errors = Map.of(ex.getField(), List.of(msg));
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.withErrors(400, msg, errors));
		}
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(400, msg));
	}

	/**
	 * The Client is authenticated, but acts on a resource they shouldn't <br>
	 * Editing or deleting another user's account <br>
	 * Throws a ForbiddenException <br>
	 * {@code 403} - client error.
	 */
	@ExceptionHandler(ForbiddenException.class)
	public ResponseEntity<ApiResponse<Void>> handleForbidden(ForbiddenException ex) {
		String msg = ex.getMessage();
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error(403, msg));
	}

	/**
	 * The Client has not proven who they are. <br>
	 * Signing in with a wrong username or password <br>
	 * Throws an UnauthorizedException <br>
	 * {@code 401} - client error.
	 */
	@ExceptionHandler(UnauthorizedException.class)
	public ResponseEntity<ApiResponse<Void>> handleUnauthorized(UnauthorizedException ex) {
		String msg = ex.getMessage();
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
		                     .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
		                     .body(ApiResponse.error(401, msg));
	}

	/**
	 * The Client hit the login or sign-up rate limit. <br>
	 * {@code 429} - client error, with {@code Retry-After} in seconds.
	 */
	@ExceptionHandler(TooManyRequestsException.class)
	public ResponseEntity<ApiResponse<Void>> handleTooManyRequests(TooManyRequestsException ex) {
		return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
		                     .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
		                     .body(ApiResponse.error(429, ex.getMessage()));
	}

	/**
	 * The Client is denied by method security, from a failed {@code @PreAuthorize}
	 * check. <br>
	 * This exception covers two different situations, so the status depends on who
	 * is calling: 1) an anonymous caller was never authenticated ({@code 401}),
	 * while a real one is authenticated but not permitted here ({@code 403}). <br>
	 * 2) any other access denial not covered by the above. <br>
	 * Caught as the parent {@code AccessDeniedException} so it also covers denials
	 * that are not the {@code AuthorizationDeniedException} subtype. <br>
	 * This reaches the advice at all, rather than Spring Security's
	 * ExceptionTranslationFilter, because method security runs inside the
	 * dispatcher - after the filter chain has already passed the request through.
	 */
	@ExceptionHandler(AccessDeniedException.class)
	public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException ex) {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		boolean anonymous = auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken;

		if (anonymous) {
			log.warn("Unauthenticated request denied: {}", ex.getMessage());
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
			                     .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
			                     .body(ApiResponse.error(401, "Authentication is required to access this resource."));
		}

		log.warn("Access denied for '{}': {}", auth.getName(), ex.getMessage());
		return ResponseEntity.status(HttpStatus.FORBIDDEN)
		                     .body(ApiResponse.error(403, "You are not authorized to perform this action."));
	}

	/**
	 * The Client sends a body Jackson cannot parse Example: malformed JSON, a
	 * stray/missing comma, or a value of the wrong type. <br>
	 * {@code 400} - client error.
	 */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ApiResponse<Void>> handleUnreadableMessage(HttpMessageNotReadableException ex) {
		log.warn("Malformed request body: {}", ex.getMostSpecificCause().getMessage());
		return ResponseEntity.status(HttpStatus.BAD_REQUEST)
		                     .body(
		                           ApiResponse.error(400,
		                                 "The request body could not be read. Please check the format and try again."));
	}

	/**
	 * The Client sends a well-formed body that fails {@code @Valid} bean validation
	 * <br>
	 * Example: renaming {@code password} to {@code passwor}. <br>
	 * This leaves the real field null and {@code @NotBlank} rejects it <br>
	 * Every failed field's message is collected so the caller sees all problems at
	 * once. <br>
	 * {@code 400} - client error.
	 */
	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {

		Map<String, List<String>> errors = ex.getBindingResult()
		                                     .getFieldErrors()
		                                     .stream()
		                                     .collect(Collectors.groupingBy(FieldError::getField, LinkedHashMap::new,
		                                           Collectors.mapping(DefaultMessageSourceResolvable::getDefaultMessage,
		                                                 Collectors.toList())));

		List<String> global = ex.getBindingResult()
		                        .getGlobalErrors()
		                        .stream()
		                        .map(DefaultMessageSourceResolvable::getDefaultMessage)
		                        .toList();

		if (!global.isEmpty())
			errors.put("_form", global);
		log.warn("Validation failed: {}", errors);

		return ResponseEntity.badRequest()
		                     .body(ApiResponse.validationError("Validation failed for one or more fields.", errors));
	}

	/**
	 * A constraint on a plain controller parameter fails, e.g.
	 * {@code @RequestParam @Size(max = 255) String description} on a multipart
	 * upload. Spring's built-in method validation throws this instead of
	 * {@link MethodArgumentNotValidException}. Same response shape as
	 * {@link #handleValidation}, keyed by parameter name. <br>
	 * {@code 400} - client error.
	 */
	@ExceptionHandler(HandlerMethodValidationException.class)
	public ResponseEntity<ApiResponse<Void>> handleParameterValidation(HandlerMethodValidationException ex) {

		Map<String, List<String>> errors = new LinkedHashMap<>();
		for (ParameterValidationResult result : ex.getParameterValidationResults()) {
			String name = result.getMethodParameter().getParameterName();
			List<String> messages = result.getResolvableErrors()
			                              .stream()
			                              .map(MessageSourceResolvable::getDefaultMessage)
			                              .toList();
			errors.computeIfAbsent(name != null ? name : "_form", k -> new ArrayList<>()).addAll(messages);
		}
		log.warn("Parameter validation failed: {}", errors);

		return ResponseEntity.badRequest()
		                     .body(ApiResponse.validationError("Validation failed for one or more fields.", errors));
	}

	/**
	 * The Client omits a required query/form parameter entirely. <br>
	 * Safe to tell the user the error that occured, it helps the user to send what
	 * we need. <br>
	 * {@code 400} - client error.
	 */
	@ExceptionHandler(MissingServletRequestParameterException.class)
	public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException ex) {
		log.warn("Missing request parameter: {}", ex.getParameterName());
		String msg = "The required parameter '" + ex.getParameterName() + "' is missing.";
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(400, msg));
	}

	/**
	 * The Client sends a multipart request without a required part. <br>
	 * Uploading a post with a description but no image. <br>
	 * Not a MissingServletRequestParameterException, so it needs its own handler,
	 * or it falls through to the generic 500. <br>
	 * {@code 400} - client error.
	 */
	@ExceptionHandler(MissingServletRequestPartException.class)
	public ResponseEntity<ApiResponse<Void>> handleMissingPart(MissingServletRequestPartException ex) {
		log.warn("Missing request part: {}", ex.getRequestPartName());
		String msg = "The required part '" + ex.getRequestPartName() + "' is missing.";
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(400, msg));
	}

	/**
	 * The Client sends a parameter whose value cannot be converted to the expected
	 * type. <br>
	 * Example : {@code /users/abc} where a numeric id is required. <br>
	 * {@code 400} - client error.
	 */
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
		log.warn("Type mismatch for parameter '{}': value [{}] could not be converted to {}", ex.getName(),
		      ex.getValue(), ex.getRequiredType() != null ? ex.getRequiredType().getSimpleName() : "?");
		String msg = "The parameter '" + ex.getName() + "' has an invalid value.";
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(400, msg));
	}

	/**
	 * Handles the case when a URL is not found. <br>
	 * User hits a URL that does not correspond to any defined controller endpoint.
	 * <br>
	 * {@code 404} - client error.
	 */
	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ApiResponse<Void>> handleNoResourceFound(NoResourceFoundException ex) {
		log.warn("Resource not found: {}", ex.getMessage());
		String msg = "The URL you are trying to call could not be found.";
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, msg));
	}

	/**
	 * Handles the case when an HTTP method is not supported for a given endpoint.
	 * <br>
	 * {@code 405} - client error.
	 */
	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
		log.warn("Http Method type not supported: {}", ex.getMethod());
		String msg = "The HTTP method '" + ex.getMethod() + "' is not supported for this endpoint.";
		return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(ApiResponse.error(405, msg));
	}

	/**
	 * The Client uploads an image over {@code max-file-size}, or a whole request
	 * over {@code max-request-size}. <br>
	 * Thrown while the multipart body is parsed, before any controller runs. <br>
	 * Every upload endpoint carries a single image, so one message covers both
	 * limits. <br>
	 * {@code 413} - client error.
	 */
	@ExceptionHandler(MaxUploadSizeExceededException.class)
	public ResponseEntity<ApiResponse<Void>> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
		log.warn("Upload too large: {}", ex.getMostSpecificCause().getMessage());
		String msg = "Image must be " + maxFileSize.toMegabytes() + " MB or smaller.";
		return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(ApiResponse.error(413, msg));
	}

	/**
	 * The Client's write collides with a rule the database enforces, usually
	 * because a concurrent request got there first. <br>
	 * Unique violation (a username taken a moment ago, a double-submitted insert) →
	 * {@code 409} <br>
	 * Foreign key violation (commenting on a post that was just deleted) →
	 * {@code 404} <br>
	 * The raw database message names constraints and columns, so it is logged,
	 * never returned. <br>
	 * Any other violation is a bug rather than a client error, so it falls through
	 * to {@code 500}.
	 */
	@ExceptionHandler(DataIntegrityViolationException.class)
	public ResponseEntity<ApiResponse<Void>> handleDataIntegrity(DataIntegrityViolationException ex) {
		log.warn("Data integrity violation [{}]: {}", SqlErrors.sqlState(ex), ex.getMostSpecificCause().getMessage());

		if (SqlErrors.isUniqueViolation(ex)) {
			String msg = "This action conflicts with a change made at the same time. Please refresh and try again.";
			return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(409, msg));
		}
		if (SqlErrors.isForeignKeyViolation(ex)) {
			String msg = "The item you are acting on no longer exists.";
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, msg));
		}
		return handleGeneric(ex);
	}

	/**
	 * Handle any unhandled exceptions that occur during request processing. <br>
	 * Logs the exception and returns a generic 500 Internal Server Error response.
	 * <br>
	 * {@code 500} - server error.
	 */
	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiResponse<Void>> handleGeneric(Exception ex) {
		log.error("Unhandled exception", ex);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
		                     .body(ApiResponse.error(500, "An unexpected error occurred. Please try again later."));
	}
}
