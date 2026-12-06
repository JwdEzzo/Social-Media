package com.instragram.project.web;

import com.instragram.project.exception.AlreadyExistsException;
import com.instragram.project.exception.BadRequestException;
import com.instragram.project.exception.ConflictException;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.exception.StorageException;
import com.instragram.project.exception.TooManyRequestsException;
import com.instragram.project.exception.UnauthorizedException;
import com.instragram.project.utils.FieldViolation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.sql.SQLException;
import java.util.List;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * Test-only controller for {@code GlobalExceptionHandlerTest}: one endpoint per exception,
 * so each handler is reached over real HTTP. {@code @TestComponent} keeps it out of
 * scanning; the test brings it in with {@code @Import}.
 */
@TestComponent
@RestController
public class ThrowingController {

	/** Raw database text with a recognisable constraint name; must never reach a client. */
	public static final String DB_MESSAGE = "ERROR: duplicate key value violates unique constraint \"uk_secret_constraint\"";

	/** An internal detail the generic 500 must not echo. */
	public static final String INTERNAL_DETAIL = "internal detail: table app_users column password_hash";

	public record Body(@NotBlank(message = "Name is required.") String name,
	      @NotBlank(message = "Code is required.") @Size(min = 3, message = "Code must be at least 3 characters.") String code) {
	}

	@GetMapping("/test/not-found")
	public void notFound() {
		throw new NotFoundException("Post not found.");
	}

	@GetMapping("/test/already-exists")
	public void alreadyExists() {
		throw new AlreadyExistsException("Already following.");
	}

	@GetMapping("/test/forbidden")
	public void forbidden() {
		throw new ForbiddenException("Not your post.");
	}

	@GetMapping("/test/bad-request")
	public void badRequest() {
		throw new BadRequestException("Cannot follow yourself.");
	}

	@GetMapping("/test/bad-request-field")
	public void badRequestWithField() {
		throw new BadRequestException("password", "New password must differ from the current one.");
	}

	@GetMapping("/test/conflict")
	public void conflict() {
		throw new ConflictException("Sign-up conflicts.", List.of());
	}

	@GetMapping("/test/conflict-fields")
	public void conflictWithFields() {
		throw new ConflictException("Sign-up conflicts.",
		      List.of(new FieldViolation("username", "Username is taken."),
		            new FieldViolation("email", "Email is taken."),
		            new FieldViolation("email", "Email is reserved.")));
	}

	@GetMapping("/test/unauthorized")
	public void unauthorized() {
		throw new UnauthorizedException("Invalid username or password.");
	}

	@GetMapping("/test/too-many")
	public void tooMany() {
		throw new TooManyRequestsException("Too many login attempts.", 42);
	}

	/**
	 * Mapped on a path that SecurityConfig opens to anonymous GETs, so an anonymous
	 * request gets past the filter chain and is stopped by method security instead,
	 * which is the only way it reaches the AccessDeniedException handler.
	 */
	@GetMapping("/api/instagram/posts/get-by-id/{id}")
	@PreAuthorize("hasRole('ADMIN')")
	public String adminOnly(@PathVariable Long id) {
		return "admin";
	}

	@PostMapping("/test/valid-body")
	public void validBody(@Valid @RequestBody Body body) {
	}

	@GetMapping("/test/param-size")
	public void paramSize(@RequestParam("bio") @Size(max = 3, message = "Bio is too long.") String bio) {
	}

	@GetMapping("/test/needs-param")
	public void needsParam(@RequestParam("q") String q) {
	}

	@PostMapping("/test/needs-part")
	public void needsPart(@RequestPart("image") MultipartFile image) {
	}

	@GetMapping("/test/typed/{id}")
	public void typed(@PathVariable("id") Long id) {
	}

	@GetMapping("/test/max-upload")
	public void maxUpload() {
		// MockMvc does not enforce multipart size limits, so the exception the
		// multipart resolver would throw is thrown here instead.
		throw new MaxUploadSizeExceededException(5L * 1024 * 1024);
	}

	@GetMapping("/test/data-integrity/{sqlState}")
	public void dataIntegrity(@PathVariable String sqlState) {
		// Shaped like the real thing: Spring's wrapper, Hibernate's wrapper, and the
		// driver's SQLException at the bottom. SqlErrors reads the most specific cause.
		SQLException driver = new SQLException(DB_MESSAGE, sqlState);
		RuntimeException hibernate = new RuntimeException("could not execute statement [" + DB_MESSAGE + "]",
		      driver);
		throw new DataIntegrityViolationException("could not execute statement; constraint [uk_secret_constraint]",
		      hibernate);
	}

	@GetMapping("/test/storage")
	public void storage() {
		throw new StorageException("put failed for posts/x.png", SdkClientException.create("secret-host:9000 refused"));
	}

	@GetMapping("/test/unexpected")
	public void unexpected() {
		throw new IllegalStateException(INTERNAL_DETAIL);
	}
}
