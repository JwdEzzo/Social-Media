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

	@ExceptionHandler(NotFoundException.class)
	public ResponseEntity<ApiResponse<Void>> handleNotFound(NotFoundException ex) {
		String msg = ex.getMessage();
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, msg));
	}

	@ExceptionHandler(AlreadyExistsException.class)
	public ResponseEntity<ApiResponse<Void>> handleAlreadyExists(AlreadyExistsException ex) {
		String msg = ex.getMessage();
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(409, msg));
	}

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

	@ExceptionHandler(BadRequestException.class)
	public ResponseEntity<ApiResponse<Void>> handleBadRequest(BadRequestException ex) {
		String msg = ex.getMessage();
		if (ex.getField() != null) {
			Map<String, List<String>> errors = Map.of(ex.getField(), List.of(msg));
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.withErrors(400, msg, errors));
		}
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(400, msg));
	}

	@ExceptionHandler(ForbiddenException.class)
	public ResponseEntity<ApiResponse<Void>> handleForbidden(ForbiddenException ex) {
		String msg = ex.getMessage();
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error(403, msg));
	}

	@ExceptionHandler(UnauthorizedException.class)
	public ResponseEntity<ApiResponse<Void>> handleUnauthorized(UnauthorizedException ex) {
		String msg = ex.getMessage();
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
		      .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
		      .body(ApiResponse.error(401, msg));
	}

	@ExceptionHandler(TooManyRequestsException.class)
	public ResponseEntity<ApiResponse<Void>> handleTooManyRequests(TooManyRequestsException ex) {
		return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
		      .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
		      .body(ApiResponse.error(429, ex.getMessage()));
	}

	/**
	 * A failed {@code @PreAuthorize}. Method security runs inside the dispatcher, so
	 * this reaches the advice instead of ExceptionTranslationFilter. Anonymous
	 * callers get 401, authenticated ones 403.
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

	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ApiResponse<Void>> handleUnreadableMessage(HttpMessageNotReadableException ex) {
		log.warn("Malformed request body: {}", ex.getMostSpecificCause().getMessage());
		return ResponseEntity.status(HttpStatus.BAD_REQUEST)
		      .body(ApiResponse.error(400, "The request body could not be read. Please check the format and try again."));
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {

		Map<String, List<String>> errors = ex.getBindingResult()
		      .getFieldErrors()
		      .stream()
		      .collect(Collectors.groupingBy(FieldError::getField, LinkedHashMap::new,
		            Collectors.mapping(DefaultMessageSourceResolvable::getDefaultMessage, Collectors.toList())));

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
	 * A constraint on a plain parameter (e.g. {@code @RequestParam @Size}) failed.
	 * Spring throws this instead of {@link MethodArgumentNotValidException}; same
	 * response shape as {@link #handleValidation}, keyed by parameter name.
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

	@ExceptionHandler(MissingServletRequestParameterException.class)
	public ResponseEntity<ApiResponse<Void>> handleMissingParam(MissingServletRequestParameterException ex) {
		log.warn("Missing request parameter: {}", ex.getParameterName());
		String msg = "The required parameter '" + ex.getParameterName() + "' is missing.";
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(400, msg));
	}

	/**
	 * A missing multipart part (e.g. a post with no image). It isn't a
	 * MissingServletRequestParameterException, so without this it would be a 500.
	 */
	@ExceptionHandler(MissingServletRequestPartException.class)
	public ResponseEntity<ApiResponse<Void>> handleMissingPart(MissingServletRequestPartException ex) {
		log.warn("Missing request part: {}", ex.getRequestPartName());
		String msg = "The required part '" + ex.getRequestPartName() + "' is missing.";
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(400, msg));
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
		log.warn("Type mismatch for parameter '{}': value [{}] could not be converted to {}", ex.getName(),
		      ex.getValue(), ex.getRequiredType() != null ? ex.getRequiredType().getSimpleName() : "?");
		String msg = "The parameter '" + ex.getName() + "' has an invalid value.";
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ApiResponse.error(400, msg));
	}

	@ExceptionHandler(NoResourceFoundException.class)
	public ResponseEntity<ApiResponse<Void>> handleNoResourceFound(NoResourceFoundException ex) {
		log.warn("Resource not found: {}", ex.getMessage());
		String msg = "The URL you are trying to call could not be found.";
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error(404, msg));
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
		log.warn("Http Method type not supported: {}", ex.getMethod());
		String msg = "The HTTP method '" + ex.getMethod() + "' is not supported for this endpoint.";
		return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).body(ApiResponse.error(405, msg));
	}

	/**
	 * An image over {@code max-file-size} or a request over {@code max-request-size},
	 * thrown before any controller runs. Every upload carries one image, so one
	 * message covers both limits.
	 */
	@ExceptionHandler(MaxUploadSizeExceededException.class)
	public ResponseEntity<ApiResponse<Void>> handleMaxUploadSize(MaxUploadSizeExceededException ex) {
		log.warn("Upload too large: {}", ex.getMostSpecificCause().getMessage());
		String msg = "Image must be " + maxFileSize.toMegabytes() + " MB or smaller.";
		return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(ApiResponse.error(413, msg));
	}

	/**
	 * A write broke a DB rule, usually because a concurrent request got there first:
	 * unique → 409, foreign key → 404, anything else is a bug → 500. The raw DB
	 * message names constraints and columns, so it is logged, never returned.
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
	 * Object storage is down or refused the request. Its message names keys and
	 * wraps the SDK's error, so it is logged, never returned.
	 */
	@ExceptionHandler(StorageException.class)
	public ResponseEntity<ApiResponse<Void>> handleStorage(StorageException ex) {
		log.error("Image storage failed: {}", ex.getMessage(), ex);
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
		      .body(ApiResponse.error(503, "Image storage is unavailable right now. Please try again later."));
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiResponse<Void>> handleGeneric(Exception ex) {
		log.error("Unhandled exception", ex);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
		      .body(ApiResponse.error(500, "An unexpected error occurred. Please try again later."));
	}
}
