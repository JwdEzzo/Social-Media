package com.instragram.project.web.controller;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.controller.AppUserController;
import com.instragram.project.dto.security.request.LoginRequest;
import com.instragram.project.dto.security.request.SignUpRequest;
import com.instragram.project.dto.security.response.LoginResponse;
import com.instragram.project.dto.user.request.SearchUserResponse;
import com.instragram.project.dto.user.request.UpdateCredentialsRequest;
import com.instragram.project.dto.user.request.UpdateProfileRequest;
import com.instragram.project.dto.user.response.GetCurrentUserResponse;
import com.instragram.project.dto.user.response.GetUserResponse;
import com.instragram.project.dto.user.response.SignUpResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.exception.TooManyRequestsException;
import com.instragram.project.exception.UnauthorizedException;
import com.instragram.project.security.ratelimit.AuthThrottle;
import com.instragram.project.service.AppUserService;
import com.instragram.project.web.WebLayerTestBase;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.multipart.MultipartFile;

@WebMvcTest(AppUserController.class)
class AppUserControllerTest extends WebLayerTestBase {

	private static final String BASE = "/api/instagram/users";
	private static final String CLIENT_IP = "203.0.113.7";

	@MockitoBean
	private AppUserService appUserService;

	@MockitoBean
	private AuthThrottle authThrottle;

	/*
	 * AuthThrottle keys its buckets on the client IP, which the controller reads
	 * from request.getRemoteAddr(). MockMvc always reports 127.0.0.1, so a fixed
	 * non-default address is set here: if the controller read anything else (a
	 * header, a constant), the verify(...) calls with CLIENT_IP would fail.
	 */
	private static RequestPostProcessor fromClientIp() {
		return request -> {
			request.setRemoteAddr(CLIENT_IP);
			return request;
		};
	}

	private static GetUserResponse bob() {
		return new GetUserResponse(2L, "bobby123", "hi", "/api/instagram/users/id/2/profile-image/preview",
		      AccountStatus.PUBLIC, LocalDateTime.of(2026, 1, 2, 3, 4), null);
	}

	private static final String LOGIN_BODY = """
	      {"username": "alice001", "password": "password123"}
	      """;

	private static final String SIGN_UP_BODY = """
	      {"email": "alice@example.com", "username": "alice001", "password": "password123"}
	      """;

	// ------------------------------------------------------------------- login

	/*
	 * Success path, in order: the throttle is consulted before the password check,
	 * then the success resets the per-user failure counter. InOrder catches the
	 * check moving after the service (a throttled client would still get its
	 * password tested) and a missing loginSucceeded (failures would pile up across
	 * successful logins until the user is locked out). The captor proves the body
	 * reached the service field for field.
	 */
	@Test
	void login_returns200WithToken_andCallsThrottleAroundService() throws Exception {
		// Arrange
		when(appUserService.login(any())).thenReturn(new LoginResponse("jwt-token", "alice001"));

		// Act
		mockMvc.perform(post(BASE + "/login").with(fromClientIp())
		                                     .contentType(MediaType.APPLICATION_JSON)
		                                     .content(LOGIN_BODY))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.token").value("jwt-token"))
		       .andExpect(jsonPath("$.username").value("alice001"))
		       .andExpect(jsonPath("$.password").doesNotExist());

		// Assert
		ArgumentCaptor<LoginRequest> sent = ArgumentCaptor.forClass(LoginRequest.class);
		InOrder order = inOrder(authThrottle, appUserService);
		order.verify(authThrottle).beforeLogin(CLIENT_IP, "alice001");
		order.verify(appUserService).login(sent.capture());
		order.verify(authThrottle).loginSucceeded(CLIENT_IP, "alice001");
		verify(authThrottle, never()).loginFailed(anyString(), anyString());
		assertEquals("alice001", sent.getValue().getUsername());
		assertEquals("password123", sent.getValue().getPassword());
	}

	/*
	 * A throttled client gets 429 with Retry-After, and the password is never
	 * checked. verifyNoInteractions(appUserService) is the point: the 429 must come
	 * before the service, or a locked-out attacker could keep testing passwords.
	 * No loginFailed either: a refused attempt is not a failed password.
	 */
	@Test
	void login_returns429AndSkipsService_whenThrottled() throws Exception {
		// Arrange
		doThrow(new TooManyRequestsException("Too many login attempts. Please try again later.", 30))
		                                                                                             .when(authThrottle)
		                                                                                             .beforeLogin(
		                                                                                                   CLIENT_IP,
		                                                                                                   "alice001");

		// Act
		mockMvc.perform(post(BASE + "/login").with(fromClientIp())
		                                     .contentType(MediaType.APPLICATION_JSON)
		                                     .content(LOGIN_BODY))
		       .andExpect(status().isTooManyRequests())
		       .andExpect(header().string("Retry-After", "30"));

		// Assert
		verifyNoInteractions(appUserService);
		verify(authThrottle).beforeLogin(CLIENT_IP, "alice001");
		verifyNoMoreInteractions(authThrottle);
	}

	/*
	 * Wrong password: the service throws UnauthorizedException, the controller
	 * records the failure (loginFailed, never loginSucceeded) and rethrows, so the
	 * client still gets the 401. Catches the catch block swallowing the exception,
	 * or recording the wrong outcome (which would let password guessing run
	 * without ever tripping the per-user limit).
	 */
	@Test
	void login_recordsFailureAndReturns401_whenServiceRejectsCredentials() throws Exception {
		// Arrange
		when(appUserService.login(any())).thenThrow(new UnauthorizedException("Invalid username or password."));

		// Act
		mockMvc.perform(post(BASE + "/login").with(fromClientIp())
		                                     .contentType(MediaType.APPLICATION_JSON)
		                                     .content(LOGIN_BODY))
		       .andExpect(status().isUnauthorized())
		       .andExpect(jsonPath("$.message").value("Invalid username or password."));

		// Assert
		InOrder order = inOrder(authThrottle, appUserService);
		order.verify(authThrottle).beforeLogin(CLIENT_IP, "alice001");
		order.verify(appUserService).login(any());
		order.verify(authThrottle).loginFailed(CLIENT_IP, "alice001");
		verify(authThrottle, never()).loginSucceeded(anyString(), anyString());
	}

	// @Valid on the login body: a too-short username is a 400 keyed by field, and
	// neither the throttle nor the service runs (validation happens before the
	// method body). Catches a dropped @Valid.
	@Test
	void login_returns400AndSkipsThrottleAndService_whenBodyInvalid() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/login").contentType(MediaType.APPLICATION_JSON).content("""
		      {"username": "al", "password": "password123"}
		      """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.username").exists());

		verifyNoInteractions(appUserService, authThrottle);
	}

	// ----------------------------------------------------------------- sign-up

	/*
	 * Sign-up answers 201 with the new account, and the per-IP limit is checked
	 * first, with the request's remote address (see fromClientIp). The response
	 * must not carry the password back. Catches ok() in place of CREATED and the
	 * throttle being called after the account already exists.
	 */
	@Test
	void signUp_returns201WithAccount_afterThrottleCheck() throws Exception {
		// Arrange
		when(appUserService.signUp(any())).thenReturn(
		      new SignUpResponse(1L, "alice001", "alice@example.com", LocalDateTime.of(2026, 11, 23, 10, 0)));

		// Act
		mockMvc.perform(post(BASE + "/sign-up").with(fromClientIp())
		                                       .contentType(MediaType.APPLICATION_JSON)
		                                       .content(SIGN_UP_BODY))
		       .andExpect(status().isCreated())
		       .andExpect(jsonPath("$.id").value(1))
		       .andExpect(jsonPath("$.username").value("alice001"))
		       .andExpect(jsonPath("$.email").value("alice@example.com"))
		       .andExpect(jsonPath("$.createdAt").value("2026-11-23 10:00:00"))
		       .andExpect(jsonPath("$.password").doesNotExist());

		// Assert
		ArgumentCaptor<SignUpRequest> sent = ArgumentCaptor.forClass(SignUpRequest.class);
		InOrder order = inOrder(authThrottle, appUserService);
		order.verify(authThrottle).beforeSignUp(CLIENT_IP);
		order.verify(appUserService).signUp(sent.capture());
		assertEquals("alice@example.com", sent.getValue().getEmail());
		assertEquals("alice001", sent.getValue().getUsername());
		assertEquals("password123", sent.getValue().getPassword());
	}

	// A throttled IP gets 429 and no account is created: the service must never
	// run once beforeSignUp throws (verifyNoInteractions is the assertion).
	@Test
	void signUp_returns429AndSkipsService_whenThrottled() throws Exception {
		// Arrange
		doThrow(new TooManyRequestsException("Too many sign-up attempts. Please try again later.", 60))
		                                                                                               .when(authThrottle)
		                                                                                               .beforeSignUp(
		                                                                                                     CLIENT_IP);

		// Act
		mockMvc.perform(post(BASE + "/sign-up").with(fromClientIp())
		                                       .contentType(MediaType.APPLICATION_JSON)
		                                       .content(SIGN_UP_BODY))
		       .andExpect(status().isTooManyRequests())
		       .andExpect(header().string("Retry-After", "60"));

		// Assert
		verifyNoInteractions(appUserService);
	}

	// @Valid on the sign-up body: one bad field is enough to prove the annotation
	// is there (the DTO tests cover every rule).
	@Test
	void signUp_returns400AndSkipsService_whenBodyInvalid() throws Exception {
		// Act + Assert
		mockMvc.perform(post(BASE + "/sign-up").contentType(MediaType.APPLICATION_JSON).content("""
		      {"email": "not-an-email", "username": "alice001", "password": "password123"}
		      """)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.email").exists());

		verifyNoInteractions(appUserService, authThrottle);
	}

	// ------------------------------------------------------- caller's own account

	// The status is toggled for the caller from the token, never a path value.
	// Catches the wrong name being passed (or a hard-coded one).
	@Test
	void toggleAccountStatus_returns200WithNewStatus_forCaller() throws Exception {
		// Arrange
		when(appUserService.toggleAccountStatus("alice001")).thenReturn(AccountStatus.PRIVATE);

		// Act + Assert
		mockMvc.perform(patch(BASE + "/toggle-account-status").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value("PRIVATE"));
		verify(appUserService).toggleAccountStatus("alice001");
	}

	// /me is the only user response with the email, and it is for the caller.
	// password and tokenVersion must never appear: they are on the entity, and
	// returning it by mistake would leak the hash and the session counter.
	@Test
	void getCurrentUser_returns200WithOwnAccount() throws Exception {
		// Arrange
		when(appUserService.getCurrentUser("alice001")).thenReturn(new GetCurrentUserResponse(1L,
		      "alice@example.com", "alice001", "bio", null, AccountStatus.PUBLIC, null, null));

		// Act + Assert
		mockMvc.perform(get(BASE + "/me").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.id").value(1))
		       .andExpect(jsonPath("$.email").value("alice@example.com"))
		       .andExpect(jsonPath("$.username").value("alice001"))
		       .andExpect(jsonPath("$.accountStatus").value("PUBLIC"))
		       .andExpect(jsonPath("$.password").doesNotExist())
		       .andExpect(jsonPath("$.tokenVersion").doesNotExist());
		verify(appUserService).getCurrentUser("alice001");
	}

	// ------------------------------------------------------------- user lookups

	// Another user's profile: the path value reaches the service. The email is
	// asserted absent because it is private to its owner (only /me returns it).
	@Test
	void getUserByUsername_returns200WithPublicFields() throws Exception {
		// Arrange
		when(appUserService.getUserByUsername("bobby123")).thenReturn(bob());

		// Act + Assert
		mockMvc.perform(get(BASE + "/username/bobby123").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.id").value(2))
		       .andExpect(jsonPath("$.username").value("bobby123"))
		       .andExpect(jsonPath("$.bioText").value("hi"))
		       .andExpect(jsonPath("$.profilePictureUrl").value("/api/instagram/users/id/2/profile-image/preview"))
		       .andExpect(jsonPath("$.email").doesNotExist())
		       .andExpect(jsonPath("$.password").doesNotExist())
		       .andExpect(jsonPath("$.tokenVersion").doesNotExist());
	}

	// One service exception for this controller: proves GlobalExceptionHandler
	// applies to it (404 JSON, not a 500).
	@Test
	void getUserByUsername_returns404_whenServiceThrowsNotFound() throws Exception {
		// Arrange
		when(appUserService.getUserByUsername("ghost999")).thenThrow(new NotFoundException("User not found."));

		// Act + Assert
		mockMvc.perform(get(BASE + "/username/ghost999").with(user("alice001")))
		       .andExpect(status().isNotFound())
		       .andExpect(jsonPath("$.message").value("User not found."));
	}

	// The numeric id from the path reaches the service.
	@Test
	void getUserById_returns200_withIdFromPath() throws Exception {
		// Arrange
		when(appUserService.getUserById(2L)).thenReturn(bob());

		// Act + Assert
		mockMvc.perform(get(BASE + "/id/2").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.username").value("bobby123"));
		verify(appUserService).getUserById(2L);
	}

	// ------------------------------------------------------------------ paging

	/*
	 * No paging params: the @PageableDefault applies (page 0, size 10, sorted by
	 * id ascending). The response is a PagedModel: content plus page metadata, and
	 * no user's email in the list.
	 */
	@Test
	void getAllUsers_usesDefaultPageable_andReturnsPagedModel() throws Exception {
		// Arrange
		when(appUserService.getAllUsers(any())).thenReturn(new PageImpl<>(List.of(bob()), PageRequest.of(0, 10), 1));

		// Act
		mockMvc.perform(get(BASE).with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].username").value("bobby123"))
		       .andExpect(jsonPath("$.content[0].email").doesNotExist())
		       .andExpect(jsonPath("$.page.totalElements").value(1))
		       .andExpect(jsonPath("$.page.size").value(10));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(appUserService).getAllUsers(pageable.capture());
		assertEquals(0, pageable.getValue().getPageNumber());
		assertEquals(10, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.ASC, "id"), pageable.getValue().getSort());
	}

	// size=1000 is clamped to spring.data.web.pageable.max-page-size (100), so a
	// client cannot ask for the whole table in one page.
	@Test
	void getAllUsers_clampsPageSizeTo100() throws Exception {
		// Arrange
		when(appUserService.getAllUsers(any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE).param("size", "1000").with(user("alice001"))).andExpect(status().isOk());

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(appUserService).getAllUsers(pageable.capture());
		assertEquals(100, pageable.getValue().getPageSize());
	}

	// @SortableBy({"id", "username"}): sorting by email would let a client infer
	// other users' emails from the order. 400 before the service runs.
	@Test
	void getAllUsers_returns400AndSkipsService_whenSortFieldNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get(BASE).param("sort", "email").with(user("alice001"))).andExpect(status().isBadRequest());

		verifyNoInteractions(appUserService);
	}

	// A client's own page, size and an allowed sort pass through unchanged, along
	// with the caller's name.
	@Test
	void getAllUsersExcludingCurrentUser_passesCallerAndClientPageable() throws Exception {
		// Arrange
		when(appUserService.getAllUsersExcludingCurrentUser(eq("alice001"), any())).thenReturn(Page.empty());

		// Act
		mockMvc.perform(get(BASE + "/excluded").param("page", "2")
		                                       .param("size", "5")
		                                       .param("sort", "username,desc")
		                                       .with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content").isArray())
		       .andExpect(jsonPath("$.page.totalElements").value(0));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(appUserService).getAllUsersExcludingCurrentUser(eq("alice001"), pageable.capture());
		assertEquals(2, pageable.getValue().getPageNumber());
		assertEquals(5, pageable.getValue().getPageSize());
		assertEquals(Sort.by(Sort.Direction.DESC, "username"), pageable.getValue().getSort());
	}

	// The list owner (path) and the viewer (token) are different arguments; the
	// service's privacy check needs both. Catches them being swapped or the
	// viewer dropped.
	@Test
	void getAllFollowers_passesUserIdAndCaller() throws Exception {
		// Arrange
		when(appUserService.getAllFollowers(eq(2L), eq("alice001"), any())).thenReturn(Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/followers/2").with(user("alice001"))).andExpect(status().isOk());
		verify(appUserService).getAllFollowers(eq(2L), eq("alice001"), any());
	}

	// Same shape as followers, for the other direction.
	@Test
	void getAllFollowings_passesUserIdAndCaller() throws Exception {
		// Arrange
		when(appUserService.getAllFollowings(eq(2L), eq("alice001"), any())).thenReturn(Page.empty());

		// Act + Assert
		mockMvc.perform(get(BASE + "/followings/2").with(user("alice001"))).andExpect(status().isOk());
		verify(appUserService).getAllFollowings(eq(2L), eq("alice001"), any());
	}

	// Likers of a post: default page size 20 and no default sort (the query fixes
	// the order). Response items are SearchUserResponse.
	@Test
	void getUsersWhoLikedPost_usesDefaultSize20Unsorted_andPassesCaller() throws Exception {
		// Arrange
		when(appUserService.getUsersWhoLikedPost(eq(9L), eq("alice001"), any())).thenReturn(
		      new PageImpl<>(List.of(new SearchUserResponse(2L, "bobby123", "hi", null)), PageRequest.of(0, 20), 1));

		// Act
		mockMvc.perform(get(BASE + "/liked-post/9").with(user("alice001")))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.content[0].id").value(2))
		       .andExpect(jsonPath("$.content[0].username").value("bobby123"))
		       .andExpect(jsonPath("$.page.totalElements").value(1));

		// Assert
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(appUserService).getUsersWhoLikedPost(eq(9L), eq("alice001"), pageable.capture());
		assertEquals(20, pageable.getValue().getPageSize());
		assertEquals(Sort.unsorted(), pageable.getValue().getSort());
	}

	// ------------------------------------------------------------ profile image

	// Public (an <img src> sends no token): the bytes come back untouched, with
	// the stored content type and an exact Content-Length.
	@Test
	void getProfileImage_returnsBytesWithStoredTypeAndLength_whenAnonymous() throws Exception {
		// Arrange
		byte[] bytes = {(byte) 0xFF, (byte) 0xD8, 0x01, 0x02};
		when(appUserService.getProfileImageBytes(2L)).thenReturn(bytes);
		when(appUserService.getProfileImageContentType(2L)).thenReturn("image/jpeg");

		// Act + Assert
		mockMvc.perform(get(BASE + "/id/2/profile-image/preview"))
		       .andExpect(status().isOk())
		       .andExpect(header().string("Content-Type", "image/jpeg"))
		       .andExpect(header().string("Content-Length", "4"))
		       .andExpect(content().bytes(bytes));
	}

	// An image stored without a type falls back to application/octet-stream
	// instead of failing to parse a null media type (a 500).
	@Test
	void getProfileImage_fallsBackToOctetStream_whenStoredTypeIsNull() throws Exception {
		// Arrange
		when(appUserService.getProfileImageBytes(2L)).thenReturn(new byte[]{1, 2});
		when(appUserService.getProfileImageContentType(2L)).thenReturn(null);

		// Act + Assert
		mockMvc.perform(get(BASE + "/id/2/profile-image/preview"))
		       .andExpect(status().isOk())
		       .andExpect(header().string("Content-Type", "application/octet-stream"))
		       .andExpect(header().string("Content-Length", "2"));
	}

	// ------------------------------------------------------ update credentials

	// The owner gets the service's new token back (old tokens stop working after
	// the change, so the client must swap it in).
	@Test
	void updateCredentials_returns200WithNewToken_whenCallerIsOwner() throws Exception {
		// Arrange
		when(appUserService.updateUserCredentials(eq("alice001"), any())).thenReturn(
		      new LoginResponse("new-token", "alice002"));

		// Act
		mockMvc.perform(put(BASE + "/username/alice001/update-credentials").with(user("alice001"))
		                                                                   .contentType(MediaType.APPLICATION_JSON)
		                                                                   .content("""
		                                                                         {"username": "alice002",
		                                                                          "oldPassword": "password123"}
		                                                                         """))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$.token").value("new-token"))
		       .andExpect(jsonPath("$.username").value("alice002"));

		// Assert
		ArgumentCaptor<UpdateCredentialsRequest> sent = ArgumentCaptor.forClass(UpdateCredentialsRequest.class);
		verify(appUserService).updateUserCredentials(eq("alice001"), sent.capture());
		assertEquals("alice002", sent.getValue().getUsername());
		assertEquals("password123", sent.getValue().getOldPassword());
	}

	// Ownership check: bob cannot change alice's credentials. The 403 must come
	// from the controller before the service is touched (verifyNoInteractions),
	// since the service trusts the username it is given.
	@Test
	void updateCredentials_returns403AndSkipsService_whenCallerIsNotOwner() throws Exception {
		// Act + Assert
		mockMvc.perform(put(BASE + "/username/alice001/update-credentials").with(user("bobby123"))
		                                                                   .contentType(MediaType.APPLICATION_JSON)
		                                                                   .content("""
		                                                                         {"oldPassword": "password123"}
		                                                                         """))
		       .andExpect(status().isForbidden())
		       .andExpect(jsonPath("$.message").value("You can only change your own credentials."));

		verifyNoInteractions(appUserService);
	}

	// @Valid on the credentials body: no current password is a 400 on that field.
	@Test
	void updateCredentials_returns400AndSkipsService_whenBodyInvalid() throws Exception {
		// Act + Assert
		mockMvc.perform(put(BASE + "/username/alice001/update-credentials").with(user("alice001"))
		                                                                   .contentType(MediaType.APPLICATION_JSON)
		                                                                   .content("""
		                                                                         {"username": "alice002"}
		                                                                         """))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.oldPassword").exists());

		verifyNoInteractions(appUserService);
	}

	// ---------------------------------------------------------- update profile

	/*
	 * Multipart PUT (MockMvc's multipart() defaults to POST, so the method is
	 * given explicitly). Both parts reach the service: the bio wrapped in an
	 * UpdateProfileRequest, and the file itself, unchanged. 204, no body.
	 */
	@Test
	void updateProfile_passesBioAndImageToService_whenCallerIsOwner() throws Exception {
		// Arrange
		MockMultipartFile image = new MockMultipartFile("profileImage", "me.png", "image/png", new byte[]{7, 8, 9});

		// Act
		mockMvc.perform(multipart(HttpMethod.PUT, BASE + "/username/alice001/update-profile-upload").file(image)
		                                                                                            .param("bioText",
		                                                                                                  "New bio")
		                                                                                            .with(user(
		                                                                                                  "alice001")))
		       .andExpect(status().isNoContent());

		// Assert
		ArgumentCaptor<UpdateProfileRequest> update = ArgumentCaptor.forClass(UpdateProfileRequest.class);
		ArgumentCaptor<MultipartFile> file = ArgumentCaptor.forClass(MultipartFile.class);
		verify(appUserService).updateUserProfileWithUpload(eq("alice001"), update.capture(), file.capture());
		assertEquals("New bio", update.getValue().getBioText());
		assertEquals("me.png", file.getValue().getOriginalFilename());
		assertArrayEquals(new byte[]{7, 8, 9}, file.getValue().getBytes());
	}

	/*
	 * Both parts are optional, and the controller passes them through as-is (see
	 * its comment): a missing bio stays null (keep the current bio) and a missing
	 * image stays null (keep the current picture). Catches the controller turning
	 * null into "" (which the service reads as "clear the bio").
	 */
	@Test
	void updateProfile_passesNullsThrough_whenNeitherPartIsSent() throws Exception {
		// Act
		mockMvc.perform(multipart(HttpMethod.PUT, BASE + "/username/alice001/update-profile-upload").with(
		      user("alice001"))).andExpect(status().isNoContent());

		// Assert
		ArgumentCaptor<UpdateProfileRequest> update = ArgumentCaptor.forClass(UpdateProfileRequest.class);
		verify(appUserService).updateUserProfileWithUpload(eq("alice001"), update.capture(), eq(null));
		assertNull(update.getValue().getBioText());
	}

	// The other half of "as-is": a blank bio is sent on as "" (clear it), not
	// dropped to null (which would silently keep the old bio).
	@Test
	void updateProfile_passesBlankBioThrough_toClearIt() throws Exception {
		// Act
		mockMvc.perform(multipart(HttpMethod.PUT, BASE + "/username/alice001/update-profile-upload").param("bioText",
		      "").with(user("alice001"))).andExpect(status().isNoContent());

		// Assert
		ArgumentCaptor<UpdateProfileRequest> update = ArgumentCaptor.forClass(UpdateProfileRequest.class);
		verify(appUserService).updateUserProfileWithUpload(eq("alice001"), update.capture(), any());
		assertEquals("", update.getValue().getBioText());
	}

	// Ownership check on the profile upload: 403 before the service.
	@Test
	void updateProfile_returns403AndSkipsService_whenCallerIsNotOwner() throws Exception {
		// Act + Assert
		mockMvc.perform(multipart(HttpMethod.PUT, BASE + "/username/alice001/update-profile-upload").param("bioText",
		      "hacked").with(user("bobby123")))
		       .andExpect(status().isForbidden())
		       .andExpect(jsonPath("$.message").value("You can only edit your own profile."));

		verifyNoInteractions(appUserService);
	}

	// The @Size on the bioText request param: 256 characters is a 400 keyed by
	// the parameter name, before the service. Catches the constraint being dropped
	// (the column would then reject it as a 500).
	@Test
	void updateProfile_returns400AndSkipsService_whenBioTooLong() throws Exception {
		// Act + Assert
		mockMvc.perform(multipart(HttpMethod.PUT, BASE + "/username/alice001/update-profile-upload").param("bioText",
		      "x".repeat(256)).with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.bioText[0]").value("Bio must be at most 255 characters"));

		verifyNoInteractions(appUserService);
	}

	// ---------------------------------------------------------- delete account

	// The owner's account is deleted with the password from the body; 204.
	@Test
	void deleteUser_returns204AndPassesPassword_whenCallerIsOwner() throws Exception {
		// Act
		mockMvc.perform(delete(BASE + "/username/alice001").with(user("alice001"))
		                                                   .contentType(MediaType.APPLICATION_JSON)
		                                                   .content("""
		                                                         {"password": "password123"}
		                                                         """))
		       .andExpect(status().isNoContent());

		// Assert
		verify(appUserService).deleteUser("alice001", "password123");
	}

	// Ownership check on delete: bob cannot delete alice even with a password in
	// the body. 403 before the service.
	@Test
	void deleteUser_returns403AndSkipsService_whenCallerIsNotOwner() throws Exception {
		// Act + Assert
		mockMvc.perform(delete(BASE + "/username/alice001").with(user("bobby123"))
		                                                   .contentType(MediaType.APPLICATION_JSON)
		                                                   .content("""
		                                                         {"password": "password123"}
		                                                         """))
		       .andExpect(status().isForbidden())
		       .andExpect(jsonPath("$.message").value("You can only delete your own account."));

		verifyNoInteractions(appUserService);
	}

	// @Valid on the delete body: a blank password is a 400 on that field.
	@Test
	void deleteUser_returns400AndSkipsService_whenPasswordBlank() throws Exception {
		// Act + Assert
		mockMvc.perform(delete(BASE + "/username/alice001").with(user("alice001"))
		                                                   .contentType(MediaType.APPLICATION_JSON)
		                                                   .content("""
		                                                         {"password": ""}
		                                                         """))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.errors.password").exists());

		verifyNoInteractions(appUserService);
	}
}
