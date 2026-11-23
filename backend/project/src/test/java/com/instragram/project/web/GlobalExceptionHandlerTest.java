package com.instragram.project.web;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Every {@code @ExceptionHandler} in {@code GlobalExceptionHandler}, reached
 * over HTTP through {@link ThrowingController}: status, body and headers as a
 * client sees them. Requests are authenticated so the security chain lets them
 * through to the handler (except where the test is about an anonymous caller).
 */
@WebMvcTest(ThrowingController.class)
@Import(ThrowingController.class)
class GlobalExceptionHandlerTest extends WebLayerTestBase {

	private ResultActions getAsAlice(String path) throws Exception {
		return mockMvc.perform(get(path).with(user("alice001")));
	}

	// The plain mappings: one exception type, one status, the exception's message
	// passed through, and no errors map. Catches a handler mapped to the wrong
	// status, or a type falling through to the generic 500.
	@ParameterizedTest(name = "{0} -> {1}")
	@CsvSource(delimiter = '|', textBlock = """
	      /test/not-found      | 404 | Post not found.
	      /test/already-exists | 409 | Already following.
	      /test/forbidden      | 403 | Not your post.
	      /test/bad-request    | 400 | Cannot follow yourself.
	      /test/conflict       | 409 | Sign-up conflicts.
	      """)
	void simpleMapping_returnsStatusAndMessage(String path, int expectedStatus, String expectedMessage)
	      throws Exception {
		// Act + Assert
		getAsAlice(path).andExpect(status().is(expectedStatus))
		                .andExpect(jsonPath("$.success").value(false))
		                .andExpect(jsonPath("$.status").value(expectedStatus))
		                .andExpect(jsonPath("$.message").value(expectedMessage))
		                .andExpect(jsonPath("$.errors").doesNotExist());
	}

	// The frontend logs out on any 401 carrying the Bearer challenge. Catches the
	// WWW-Authenticate header going missing on the login failure path.
	@Test
	void unauthorized_returns401WithBearerChallenge() throws Exception {
		// Act + Assert
		getAsAlice("/test/unauthorized").andExpect(status().isUnauthorized())
		                                .andExpect(header().string("WWW-Authenticate", "Bearer"))
		                                .andExpect(jsonPath("$.status").value(401))
		                                .andExpect(jsonPath("$.message").value("Invalid username or password."));
	}

	// The login/sign-up throttle tells the client when to retry. Catches
	// Retry-After missing or not taken from getRetryAfterSeconds() (42 here).
	@Test
	void tooManyRequests_returns429WithRetryAfter() throws Exception {
		// Act + Assert
		getAsAlice("/test/too-many").andExpect(status().isTooManyRequests())
		                            .andExpect(header().string("Retry-After", "42"))
		                            .andExpect(jsonPath("$.status").value(429))
		                            .andExpect(jsonPath("$.message").value("Too many login attempts."));
	}

	/*
	 * AccessDeniedException, anonymous row. The endpoint sits on a path
	 * SecurityConfig opens to anonymous GETs, so the request passes the filter
	 * chain and is stopped by a real @PreAuthorize inside the dispatcher. The
	 * handler then sees an anonymous SecurityContext and must answer 401 (+ Bearer),
	 * not 403: a logged-out user needs to log in, not be told "forbidden".
	 */
	@Test
	void accessDenied_returns401_whenAnonymous() throws Exception {
		// Act + Assert
		mockMvc.perform(get("/api/instagram/posts/get-by-id/1"))
		       .andExpect(status().isUnauthorized())
		       .andExpect(header().string("WWW-Authenticate", "Bearer"))
		       .andExpect(jsonPath("$.status").value(401))
		       .andExpect(jsonPath("$.message").value("Authentication is required to access this resource."));
	}

	// AccessDeniedException, authenticated row: the same failing @PreAuthorize for
	// a logged-in user without the role is a 403 with no Bearer challenge (a
	// challenge would make the frontend log a valid user out).
	@Test
	void accessDenied_returns403_whenAuthenticated() throws Exception {
		// Act + Assert
		getAsAlice("/api/instagram/posts/get-by-id/1").andExpect(status().isForbidden())
		                                              .andExpect(header().doesNotExist("WWW-Authenticate"))
		                                              .andExpect(jsonPath("$.status").value(403))
		                                              .andExpect(jsonPath("$.message")
		                                                                              .value(
		                                                                                    "You are not authorized to perform this action."));
	}

	// @Valid on a body: errors keyed by field, each a list holding every message
	// for that field (code fails both @NotBlank and @Size). Catches the handler
	// keeping only the first message per field, which would hide problems from the
	// sign-up form.
	@Test
	void invalidBody_returns400WithErrorsPerField() throws Exception {
		// Act + Assert
		mockMvc.perform(post("/test/valid-body").with(user("alice001"))
		                                        .contentType(MediaType.APPLICATION_JSON)
		                                        .content("""
		                                              {"name": "", "code": ""}
		                                              """))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.status").value(400))
		       .andExpect(jsonPath("$.message").value("Validation failed for one or more fields."))
		       .andExpect(jsonPath("$.errors.name").value(containsInAnyOrder("Name is required.")))
		       .andExpect(jsonPath("$.errors.code")
		                                           .value(containsInAnyOrder("Code is required.",
		                                                 "Code must be at least 3 characters.")));
	}

	// A constraint on a plain @RequestParam (like the bioText @Size in
	// AppUserController) throws HandlerMethodValidationException, not
	// MethodArgumentNotValidException. Catches it falling through to a 500.
	@Test
	void invalidRequestParam_returns400WithErrorsByParameterName() throws Exception {
		// Act + Assert
		mockMvc.perform(get("/test/param-size").param("bio", "too long").with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.status").value(400))
		       .andExpect(jsonPath("$.errors.bio[0]").value("Bio is too long."));
	}

	// Malformed JSON is a 400 with a fixed message. The body must not echo
	// Jackson's parser text ("Unexpected character ... at [Source: ...]"), which
	// names internal classes and fragments of the request.
	@Test
	void malformedJson_returns400WithoutParserDetails() throws Exception {
		// Act + Assert
		mockMvc.perform(post("/test/valid-body").with(user("alice001"))
		                                        .contentType(MediaType.APPLICATION_JSON)
		                                        .content("{\"name\": \"x\", oops"))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.message")
		                                       .value(
		                                             "The request body could not be read. Please check the format and try again."))
		       .andExpect(content().string(not(containsString("Unexpected"))))
		       .andExpect(content().string(not(containsString("JSON parse error"))))
		       .andExpect(content().string(not(containsString("Source"))));
	}

	// A missing required query parameter names the parameter, so the client can
	// fix the call. Catches it falling through to the generic 500.
	@Test
	void missingParam_returns400NamingTheParameter() throws Exception {
		// Act + Assert
		getAsAlice("/test/needs-param").andExpect(status().isBadRequest())
		                               .andExpect(jsonPath("$.message")
		                                                               .value("The required parameter 'q' is missing."));
	}

	// B48: a multipart request without its required part is a 400, not a 500.
	// MissingServletRequestPartException is not a MissingServletRequestParameter
	// one, so it needs its own handler.
	@Test
	void missingPart_returns400NamingThePart() throws Exception {
		// Arrange: a multipart request carrying some other part, but not "image"
		MockMultipartFile other = new MockMultipartFile("other", "a.txt", "text/plain", new byte[]{1});

		// Act + Assert
		mockMvc.perform(multipart("/test/needs-part").file(other).with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.message").value("The required part 'image' is missing."));
	}

	// /typed/abc where a Long is expected: 400 naming the parameter, without
	// echoing the bad value or the Java type. Catches a 500 from the conversion.
	@Test
	void typeMismatch_returns400NamingTheParameter() throws Exception {
		// Act + Assert
		getAsAlice("/test/typed/abc").andExpect(status().isBadRequest())
		                             .andExpect(jsonPath("$.message").value("The parameter 'id' has an invalid value."));
	}

	// A known path called with an unsupported verb is a 405, not a 500 or a 404.
	@Test
	void methodNotSupported_returns405() throws Exception {
		// Act + Assert
		mockMvc.perform(delete("/test/typed/1").with(user("alice001")))
		       .andExpect(status().isMethodNotAllowed())
		       .andExpect(jsonPath("$.status").value(405))
		       .andExpect(jsonPath("$.message").value("The HTTP method 'DELETE' is not supported for this endpoint."));
	}

	// An unmapped URL (authenticated, so security does not answer first) is the
	// 404 JSON, not Spring's whitelabel page or a 500.
	@Test
	void noResourceFound_returns404() throws Exception {
		// Act + Assert
		getAsAlice("/test/nothing-here").andExpect(status().isNotFound())
		                                .andExpect(jsonPath("$.status").value(404))
		                                .andExpect(jsonPath("$.message")
		                                                                .value(
		                                                                      "The URL you are trying to call could not be found."));
	}

	// Upload over the limit: 413 and a message naming the configured limit
	// (spring.servlet.multipart.max-file-size=5MB). Catches the limit being
	// hard-coded in the message and drifting from the real setting.
	@Test
	void maxUploadSize_returns413NamingConfiguredLimit() throws Exception {
		// Act + Assert
		getAsAlice("/test/max-upload").andExpect(status().isPayloadTooLarge())
		                              .andExpect(jsonPath("$.status").value(413))
		                              .andExpect(jsonPath("$.message").value("Image must be 5 MB or smaller."));
	}

	/*
	 * DataIntegrityViolationException, three rows. ThrowingController builds the
	 * exception like the real one (Spring wrapper > Hibernate wrapper > driver
	 * SQLException carrying the SQLState), because SqlErrors reads the SQLState
	 * from the most specific cause. 23505 (unique) is 409, 23503 (foreign key) is
	 * 404, anything else (23502, not-null) is a bug and a 500. In every row the
	 * raw database text names a constraint ("uk_secret_constraint"): asserting it
	 * is absent catches the handler returning ex.getMessage() or the cause's
	 * message, which would leak schema details.
	 */
	@ParameterizedTest(name = "SQLState {0} -> {1}")
	@CsvSource(delimiter = '|', textBlock = """
	      23505 | 409 | This action conflicts with a change made at the same time. Please refresh and try again.
	      23503 | 404 | The item you are acting on no longer exists.
	      23502 | 500 | An unexpected error occurred. Please try again later.
	      """)
	void dataIntegrity_mapsSqlStateAndHidesDatabaseMessage(String sqlState, int expectedStatus, String expectedMessage)
	      throws Exception {
		// Act + Assert
		getAsAlice("/test/data-integrity/" + sqlState).andExpect(status().is(expectedStatus))
		                                              .andExpect(jsonPath("$.status").value(expectedStatus))
		                                              .andExpect(jsonPath("$.message").value(expectedMessage))
		                                              .andExpect(
		                                                    content().string(not(containsString("uk_secret_constraint"))))
		                                              .andExpect(content().string(not(containsString("duplicate key"))));
	}

	// A ConflictException with field violations groups them by field, keeping
	// every message (email has two). The frontend's sign-up form reads this map to
	// mark both fields at once.
	@Test
	void conflictWithViolations_returns409WithErrorsByField() throws Exception {
		// Act + Assert
		getAsAlice("/test/conflict-fields").andExpect(status().isConflict())
		                                   .andExpect(jsonPath("$.message").value("Sign-up conflicts."))
		                                   .andExpect(jsonPath("$.errors.username[0]").value("Username is taken."))
		                                   .andExpect(jsonPath("$.errors.email")
		                                                                        .value(containsInAnyOrder(
		                                                                              "Email is taken.",
		                                                                              "Email is reserved.")));
	}

	// A BadRequestException tied to a field reports it in errors, so the form can
	// show the message under that input. (Without a field, errors is absent: see
	// the simple-mapping row for /test/bad-request.)
	@Test
	void badRequestWithField_returns400WithThatFieldInErrors() throws Exception {
		// Act + Assert
		getAsAlice("/test/bad-request-field").andExpect(status().isBadRequest())
		                                     .andExpect(jsonPath("$.message")
		                                                                     .value(
		                                                                           "New password must differ from the current one."))
		                                     .andExpect(jsonPath("$.errors.password[0]")
		                                                                                .value(
		                                                                                      "New password must differ from the current one."));
	}

	// Anything unhandled is a 500 with a fixed message. The body must carry
	// nothing from the exception: not its message (an internal detail here), its
	// class name, or a stack frame. Catches a handler that "helpfully" returns
	// ex.getMessage() or ex.toString().
	@Test
	void unexpectedException_returns500WithGenericMessageOnly() throws Exception {
		// Act + Assert
		getAsAlice("/test/unexpected").andExpect(status().isInternalServerError())
		                              .andExpect(jsonPath("$.success").value(false))
		                              .andExpect(jsonPath("$.status").value(500))
		                              .andExpect(jsonPath("$.message")
		                                                              .value(
		                                                                    "An unexpected error occurred. Please try again later."))
		                              .andExpect(jsonPath("$.errors").doesNotExist())
		                              .andExpect(
		                                    content().string(not(containsString(ThrowingController.INTERNAL_DETAIL))))
		                              .andExpect(content().string(not(containsString("IllegalStateException"))))
		                              .andExpect(content().string(not(containsString("at com.instragram"))))
		                              .andExpect(content().string(not(containsString("trace"))));
	}
}
