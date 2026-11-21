package com.instragram.project.controller;

import com.instragram.project.configuration.SortableBy;
import com.instragram.project.dto.TextLimits;
import com.instragram.project.dto.security.request.LoginRequest;
import com.instragram.project.dto.security.request.SignUpRequest;
import com.instragram.project.dto.security.response.LoginResponse;
import com.instragram.project.dto.user.request.DeleteAccountRequest;
import com.instragram.project.dto.user.request.SearchUserResponse;
import com.instragram.project.dto.user.request.UpdateCredentialsRequest;
import com.instragram.project.dto.user.request.UpdateProfileRequest;
import com.instragram.project.dto.user.response.GetCurrentUserResponse;
import com.instragram.project.dto.user.response.GetUserResponse;
import com.instragram.project.dto.user.response.SignUpResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.UnauthorizedException;
import com.instragram.project.security.ratelimit.AuthThrottle;
import com.instragram.project.service.AppUserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/instagram/users")
@Slf4j
public class AppUserController {

	private final AppUserService appUserService;
	private final AuthThrottle authThrottle;

	public AppUserController(AppUserService appUserService, AuthThrottle authThrottle) {
		this.appUserService = appUserService;
		this.authThrottle = authThrottle;
	}

	// POST: Login (rate-limited per IP and per IP + username, see AuthThrottle)
	@PostMapping("/login")
	public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest loginRequest,
	      HttpServletRequest httpRequest) {
		String ip = httpRequest.getRemoteAddr();
		String username = loginRequest.getUsername();
		authThrottle.beforeLogin(ip, username);
		LoginResponse response;
		try {
			response = appUserService.login(loginRequest);
		} catch (UnauthorizedException e) {
			authThrottle.loginFailed(ip, username);
			throw e;
		}
		authThrottle.loginSucceeded(ip, username);
		return ResponseEntity.ok(response);
	}

	// POST: Sign Up (rate-limited per IP, see AuthThrottle)
	@PostMapping("/sign-up")
	public ResponseEntity<SignUpResponse> signUp(@Valid @RequestBody SignUpRequest request,
	      HttpServletRequest httpRequest) {
		authThrottle.beforeSignUp(httpRequest.getRemoteAddr());
		SignUpResponse response = appUserService.signUp(request);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	// PATCH: Toggle the caller's own account status
	@PatchMapping("/toggle-account-status")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<AccountStatus> toggleAccountStatus(Authentication authentication) {
		AccountStatus newStatus = appUserService.toggleAccountStatus(authentication.getName());
		return ResponseEntity.ok(newStatus);
	}

	// GET: All users, paginated — ?page=0&size=20&sort=username,asc
	@GetMapping
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<PagedModel<GetUserResponse>> getAllUsers(
	      @SortableBy({"id", "username"}) @PageableDefault(size = 10, sort = "id") Pageable pageable) {
		Page<GetUserResponse> page = appUserService.getAllUsers(pageable);
		return ResponseEntity.ok(new PagedModel<>(page));
	}

	// GET: The caller's own account (includes email). The token decides who "me" is,
	// so there's no username in the path for someone to swap out.
	@GetMapping("/me")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<GetCurrentUserResponse> getCurrentUser(Authentication authentication) {
		GetCurrentUserResponse response = appUserService.getCurrentUser(authentication.getName());
		return ResponseEntity.ok(response);
	}

	// GET: User by username
	@GetMapping("/username/{username}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<GetUserResponse> getUserByUsername(@PathVariable String username) {
		GetUserResponse response = appUserService.getUserByUsername(username);
		return ResponseEntity.ok(response);
	}

	// GET: User by ID
	@GetMapping("/id/{id}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<GetUserResponse> getUserById(@PathVariable Long id) {
		GetUserResponse response = appUserService.getUserById(id);
		return ResponseEntity.ok(response);
	}

	// GET: All users except the currently logged in user, paginated —
	// ?page=0&size=20&sort=username,asc
	@GetMapping("/excluded")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<PagedModel<GetUserResponse>> getAllUsersExcludingCurrentUser(
	      @SortableBy({"id", "username"}) @PageableDefault(size = 10, sort = "id") Pageable pageable,
	      Authentication authentication) {
		Page<GetUserResponse> page = appUserService.getAllUsersExcludingCurrentUser(authentication.getName(), pageable);
		return ResponseEntity.ok(new PagedModel<>(page));
	}

	// GET: All followers of a user, paginated — ?page=0&size=20&sort=username,asc
	@GetMapping("/followers/{userId}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<PagedModel<GetUserResponse>> getAllFollowers(@PathVariable Long userId,
	      @SortableBy({"id", "username"}) @PageableDefault(size = 10, sort = "id") Pageable pageable,
	      Authentication authentication) {
		Page<GetUserResponse> page = appUserService.getAllFollowers(userId, authentication.getName(), pageable);
		return ResponseEntity.ok(new PagedModel<>(page));
	}

	// GET: All users that a user follows, paginated —
	// ?page=0&size=20&sort=username,asc
	@GetMapping("/followings/{userId}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<PagedModel<GetUserResponse>> getAllFollowings(@PathVariable Long userId,
	      @SortableBy({"id", "username"}) @PageableDefault(size = 10, sort = "id") Pageable pageable,
	      Authentication authentication) {
		Page<GetUserResponse> page = appUserService.getAllFollowings(userId, authentication.getName(), pageable);
		return ResponseEntity.ok(new PagedModel<>(page));
	}

	// GET : Users who liked a post, most recent like first, paginated
	@GetMapping("/liked-post/{postId}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<PagedModel<SearchUserResponse>> getUsersWhoLikedPost(@PathVariable Long postId,
	      // The query fixes the order (newest like first); the frontend still sends
	      // sort=id, which only breaks ties on the like row
	      @SortableBy("id") @PageableDefault(size = 20) Pageable pageable, Authentication authentication) {
		return ResponseEntity.ok(
		      new PagedModel<>(appUserService.getUsersWhoLikedPost(postId, authentication.getName(), pageable)));
	}

	// GET: serve image bytes for a post
	@GetMapping(value = "/id/{id}/profile-image/preview")
	public ResponseEntity<Resource> getProfileImage(@PathVariable Long id) {
		byte[] bytes = appUserService.getProfileImageBytes(id);
		String contentType = appUserService.getProfileImageContentType(id);
		ByteArrayResource resource = new ByteArrayResource(bytes);
		return ResponseEntity.ok()
		                     .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(bytes.length))
		                     .contentType(MediaType
		                                           .parseMediaType(contentType != null
		                                                 ? contentType
		                                                 : MediaType.APPLICATION_OCTET_STREAM_VALUE))
		                     .body(resource);
	}

	// PUT: Update credentials (email, username, password); returns a new token
	@PutMapping("/username/{username}/update-credentials")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<LoginResponse> updateUserCredentials(@PathVariable String username,
	      @Valid @RequestBody UpdateCredentialsRequest request, Authentication authentication) {

		if (!authentication.getName().equals(username)) {
			throw new ForbiddenException("You can only change your own credentials.");
		}

		LoginResponse response = appUserService.updateUserCredentials(username, request);
		return ResponseEntity.ok(response);
	}

	// PUT: Update profile with image upload
	@PutMapping(value = "/username/{username}/update-profile-upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<Void> updateUserProfileWithUpload(@PathVariable String username,
	      @RequestParam(value = "bioText", required = false) @Size(max = TextLimits.MAX_TEXT, message = "Bio must be at most 255 characters") String bioText,
	      @RequestParam(value = "profileImage", required = false) MultipartFile image,
	      Authentication authentication) {

		if (!authentication.getName().equals(username)) {
			throw new ForbiddenException("You can only edit your own profile.");
		}

		// Passed through as-is: null (not sent) keeps the bio, blank clears it
		UpdateProfileRequest update = new UpdateProfileRequest();
		update.setBioText(bioText);

		appUserService.updateUserProfileWithUpload(username, update, image);
		return ResponseEntity.noContent().build();
	}

	// DELETE: Delete own account
	@DeleteMapping("/username/{username}")
	@PreAuthorize("isAuthenticated()")
	public ResponseEntity<Void> deleteUser(@PathVariable String username,
	      @Valid @RequestBody DeleteAccountRequest request, Authentication authentication) {

		if (!authentication.getName().equals(username)) {
			throw new ForbiddenException("You can only delete your own account.");
		}

		appUserService.deleteUser(username, request.getPassword());
		return ResponseEntity.noContent().build();
	}

}
