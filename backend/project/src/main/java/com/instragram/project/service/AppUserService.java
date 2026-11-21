package com.instragram.project.service;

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
import com.instragram.project.exception.AlreadyExistsException;
import com.instragram.project.exception.BadRequestException;
import com.instragram.project.exception.ConflictException;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.exception.UnauthorizedException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.Post;
import com.instragram.project.model.ProfilePicture;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.FollowRepository;
import com.instragram.project.repository.PostLikeRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.repository.ProfilePictureRepository;
import com.instragram.project.security.jwt.JwtService;
import com.instragram.project.security.users.AppUserPrincipal;
import com.instragram.project.utils.FieldViolation;
import com.instragram.project.utils.SqlErrors;
import jakarta.transaction.Transactional;
import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

@Service
@Log4j2
@RequiredArgsConstructor
public class AppUserService {

	private final AppUserRepository appUserRepository;
	private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
	private final JwtService jwtService;
	private final AuthenticationManager authenticationManager;
	private final FollowRepository followRepository;
	private final MappingMethods mappingMethods;
	private final ProfilePictureRepository profilePictureRepository;
	private final PostLikeRepository postLikeRepository;
	private final FollowService followService;
	private final PostRepository postRepository;
	private final ImageUploadValidator imageUploadValidator;

	/**
	 * Sign up a new user with the {@link SignUpRequest} <br>
	 * Checks if the data already exists in DB <br>
	 * 
	 * @return {@link SignUpResponse} with the newly created user data and a JWT
	 *         token. <br>
	 */
	@Transactional
	public SignUpResponse signUp(SignUpRequest request) {
		validateSignUpRequestOrThrow(request);
		AppUser appUser = mappingMethods.convertSignUpRequestToAppUserEntity(request);

		try {
			AppUser saved = appUserRepository.saveAndFlush(appUser);
			return mappingMethods.convertAppUserEntityToSignUpResponse(saved);
		} catch (DataIntegrityViolationException e) {
			if (!SqlErrors.isUniqueViolation(e)) {
				throw e;
			}
			throw new AlreadyExistsException("That username or email is already taken.", e);
		}
	}

	// The caller's own account, including private fields; username comes from the token
	public GetCurrentUserResponse getCurrentUser(String username) {
		AppUser user = getUserByUsernameOrThrow(username);
		return mappingMethods.convertAppUserEntityToGetCurrentUserResponse(user);
	}

	public GetUserResponse getUserByUsername(String username) {
		AppUser user = getUserByUsernameOrThrow(username);
		return mappingMethods.convertAppUserEntityToGetUserResponse(user);
	}

	public GetUserResponse getUserById(Long id) {
		AppUser user = getUserByIdOrThrow(id);
		return mappingMethods.convertAppUserEntityToGetUserResponse(user);
	}

	/**
	 * Get a page of {@code AppUser}s and return it as a page of GetUserResponse.
	 * The {@code Pageable} carries the page number, size and sort, and the returned
	 * {@link Page} carries the total count so the caller can render pagination
	 * controls.
	 */
	public Page<GetUserResponse> getAllUsers(Pageable pageable) {
		return appUserRepository.findAll(pageable).map(mappingMethods::convertAppUserEntityToGetUserResponse);
	}

	public Page<GetUserResponse> getAllUsersExcludingCurrentUser(String username, Pageable pageable) {
		return appUserRepository.findByUsernameNot(username, pageable)
		                        .map(mappingMethods::convertAppUserEntityToGetUserResponse);
	}

	/**
	 * Toggle the account status of the caller between PUBLIC and PRIVATE.<br>
	 * Going PUBLIC accepts every pending follow request, since a public account has
	 * no one left to approve; going PRIVATE keeps existing followers.
	 */
	@Transactional
	public AccountStatus toggleAccountStatus(String username) {
		// Step 1: Retrieve the caller.
		AppUser user = getUserByUsernameOrThrow(username);
		// Step 2: Toggle the account status.
		if (user.getAccountStatus() == AccountStatus.PUBLIC) {
			user.setAccountStatus(AccountStatus.PRIVATE);
		} else {
			user.setAccountStatus(AccountStatus.PUBLIC);
			// Step 3: Nobody needs approval any more, so accept the pending requests.
			followService.acceptAllPendingRequests(user);
		}
		// Step 4: Save the change and return the new status.
		appUserRepository.save(user);
		return user.getAccountStatus();
	}

	/**
	 * Find a page of followers of a certain user and return it as a page of
	 * GetUserResponse. The {@code Pageable} carries the page number, size and sort,
	 * and the returned {@link Page} carries the total count so the caller can
	 * render pagination controls.
	 */
	public Page<GetUserResponse> getAllFollowers(Long userId, String viewerUsername, Pageable pageable) {

		// Private account: only the owner and followers may see who is in the list
		followService.requireCanView(viewerUsername, getUserByIdOrThrow(userId));

		return followRepository.findFollowersByUserId(userId, pageable)
		                       .map(mappingMethods::convertAppUserEntityToGetUserResponse);
	}

	/**
	 * Find a page of the users that are followed by a certain user and return it as
	 * a page of GetUserResponse.
	 */
	public Page<GetUserResponse> getAllFollowings(Long userId, String viewerUsername, Pageable pageable) {

		// Private account: only the owner and followers may see who is in the list
		followService.requireCanView(viewerUsername, getUserByIdOrThrow(userId));

		return followRepository.findFollowingsByUserId(userId, pageable)
		                       .map(mappingMethods::convertAppUserEntityToGetUserResponse);
	}

	/**
	 * Get Users who liked a post, most recent like first
	 */
	public Page<SearchUserResponse> getUsersWhoLikedPost(Long postId, String viewerUsername, Pageable pageable) {
		Post post = postRepository.findById(postId)
		                          .orElseThrow(() -> new NotFoundException("Post with id " + postId + " was not found."));
		followService.requireCanView(viewerUsername, post.getAppUser());
		return postLikeRepository.findLikersByPostId(postId, pageable)
		                         .map(mappingMethods::convertAppUserEntityToSearchUserResponse);
	}

	/**
	 * Update the credentials of the caller, including email, username, and
	 * password. <br>
	 * The old password must be provided for verification. <br>
	 * Every field is optional: a blank one leaves that credential untouched. <br>
	 * A field that carries the value the account already has is an error, throws
	 * {@code 400} instead of succeeding. <br>
	 * A field that collides with <b>another</b> account still answers {@code 409}.
	 *
	 * @param username the caller's own username, resolved from the SecurityContext.
	 * Never accept this from the request.
	 */
	public LoginResponse updateUserCredentials(String username, UpdateCredentialsRequest newUser) {

		// Step 1: Get the caller by username or throw NotFoundException if not found
		AppUser user = getUserByUsernameOrThrow(username);

		// Step 2: The old password proves the caller owns the account; every change
		// below depends on it.
		if (!encoder.matches(newUser.getOldPassword(), user.getPassword())) {
			throw new BadRequestException("oldPassword", "The old password is incorrect.");
		}
		// Step 3: Check if request fields are provided
		if (StringUtils.hasText(newUser.getEmail())) {
			if (newUser.getEmail().equalsIgnoreCase(user.getEmail())) {
				throw new BadRequestException("email", "The new email must be different from the current email.");
			}
			checkUserExistsByEmailOrThrow(newUser.getEmail());
			user.setEmail(newUser.getEmail());
		}

		if (StringUtils.hasText(newUser.getUsername())) {
			if (newUser.getUsername().equals(user.getUsername())) {
				throw new BadRequestException("username", "The new username must be different from the current username.");
			}
			checkUserExistsByUsernameOrThrow(newUser.getUsername());
			user.setUsername(newUser.getUsername());
		}

		if (StringUtils.hasText(newUser.getNewPassword())) {
			if (encoder.matches(newUser.getNewPassword(), user.getPassword())) {
				throw new BadRequestException("newPassword",
				      "The new password must be different from the current password.");
			}
			user.setPassword(encoder.encode(newUser.getNewPassword()));
			// Log out every other session: tokens issued before this carry the old version.
			user.setTokenVersion(user.getTokenVersion() + 1);
		}
		// Step 4: Update the timestamp, save, and return the user.
		user.setUpdatedAt(LocalDateTime.now());
		try {
			appUserRepository.saveAndFlush(user);
		} catch (DataIntegrityViolationException e) {
			if (!SqlErrors.isUniqueViolation(e)) {
				throw e;
			}
			throw new AlreadyExistsException("That username or email was just taken by another account.", e);
		}
		// Step 5: Issue a new token. The old one names the old username (gone after a
		// rename) or the old token version (after a password change), so it fails on
		// the very next request.
		String token = jwtService.generateToken(user);
		return new LoginResponse(token, user.getUsername());
	}

	/**
	 * Update the caller's profile, including bio and profile picture upload. If a
	 * new image is provided, it replaces any previously uploaded profile picture.
	 *
	 * @param username the caller's own username, resolved from the SecurityContext.
	 */
	@Transactional
	public void updateUserProfileWithUpload(String username, UpdateProfileRequest updateDto, MultipartFile image) {

		// Step 1: Get the caller
		AppUser user = getUserByUsernameOrThrow(username);

		// Bio: null means it wasn't sent, so keep it. Otherwise it replaces the bio,
		// and blank text clears it (stored as null, so "No bio available" shows).
		String bioText = updateDto.getBioText();
		if (bioText != null) {
			user.setBioText(StringUtils.hasText(bioText) ? bioText : null);
		}

		// Step 2: If no image is provided, only the bio changes
		if (image == null || image.isEmpty()) {
			user.setUpdatedAt(LocalDateTime.now());
			appUserRepository.save(user);
			return;
		}
		try {
			// The type comes from the bytes, never from the client's Content-Type (B23)
			byte[] data = image.getBytes();
			String type = imageUploadValidator.requireAllowedType(data,
			      "The uploaded profile picture must be a JPEG, PNG, GIF or WebP image.");

			// Step 3: Update the timestamp, flag the profile picture, and save the user
			user.setUpdatedAt(LocalDateTime.now());
			user.setHasProfilePicture(true);
			appUserRepository.save(user);

			ProfilePicture picture = profilePictureRepository.findByAppUserId(user.getId())
			                                                 .orElseGet(ProfilePicture::new);
			picture.setAppUser(user);
			picture.setImageData(data);
			picture.setImageName(image.getOriginalFilename());
			picture.setImageType(type);
			picture.setImageSize(image.getSize());
			profilePictureRepository.save(picture);
		} catch (IOException e) {
			throw new RuntimeException("Failed to save uploaded image", e);
		}
	}

	/**
	 * Verify user credentials and generate a JWT token if valid. <br>
	 * No lookup for the user in DB. {@code AuthenticationManager.authenticate(..)}
	 * already resolves the user through AppUserDetailsService, which throws
	 * UsernameNotFoundException (an AuthenticationException), gets caught. <br>
	 */
	public LoginResponse login(LoginRequest loginRequestDto) {
		try {
			// Step 1: Authenticate the user with the provided credentials
			Authentication auth = authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(
			      loginRequestDto.getUsername(), loginRequestDto.getPassword()));

			// Step 2: Generate a JWT token for the authenticated user and return
			// LoginResponse. The principal already holds the AppUser loaded during
			// authentication, so its id and token version need no extra lookup.
			AppUser user = ((AppUserPrincipal) auth.getPrincipal()).getAppUser();
			String token = jwtService.generateToken(user);
			return new LoginResponse(token, user.getUsername());

			// Step 3: Catch if Step 1 throws
		} catch (AuthenticationException e) {
			log.warn("Failed login attempt for username: {}", loginRequestDto.getUsername());
			throw new UnauthorizedException("The credentials provided are not valid.");
		}
	}

	/**
	 * Delete the caller's account after verifying the password.
	 *
	 * @param username
	 *            the caller's own username, resolved from the SecurityContext.
	 *            Never accept this from the request.
	 */
	public void deleteUser(String username, String password) {
		// Step 1: Retrieve the caller and verify the password
		AppUser user = getUserByUsernameOrThrow(username);
		if (!encoder.matches(password, user.getPassword())) {
			throw new ForbiddenException("The credentials provided are not valid.");
		}
		// Step 2: Delete the user
		appUserRepository.delete(user);
		log.info("User account deleted successfully: " + username);
	}

	/**
	 * Get the profile image bytes of a user by their id. Throws NotFoundException
	 * if the profile picture is not found.
	 */
	@Transactional
	public byte[] getProfileImageBytes(Long id) {
		return profilePictureRepository.findByAppUserId(id)
		                               .map(ProfilePicture::getImageData)
		                               .orElseThrow(() -> new NotFoundException(
		                                     "No profile picture is stored for user with id " + id + "."));
	}

	/**
	 * Get the content type of a user's profile image by their id. Returns
	 * APPLICATION_OCTET_STREAM if the profile picture is not found.
	 */
	@Transactional
	public String getProfileImageContentType(Long id) {
		return profilePictureRepository.findByAppUserId(id)
		                               .map(ProfilePicture::getImageType)
		                               .orElse(MediaType.APPLICATION_OCTET_STREAM_VALUE);
	}

	// ===================== PRIVATE HELPERS =====================
	/**
	 * Get user by username or throw NotFoundException if not found.
	 */
	private AppUser getUserByUsernameOrThrow(String username) {
		return appUserRepository.findByUsername(username)
		                        .orElseThrow(() -> new NotFoundException("User '" + username + "' was not found."));
	}

	/**
	 * Get user by id or throw NotFoundException if not found.
	 */
	private AppUser getUserByIdOrThrow(Long id) {
		return appUserRepository.findById(id)
		                        .orElseThrow(() -> new NotFoundException("User with id " + id + " was not found."));
	}

	/**
	 * Check if a user exists by username and throw AlreadyExistsException if it
	 * does.
	 */
	private void checkUserExistsByUsernameOrThrow(String username) {
		if (appUserRepository.existsByUsername(username)) {
			throw new AlreadyExistsException("The username '" + username + "' is already taken.");
		}
	}

	/**
	 * Check if a user exists by email and throw AlreadyExistsException if it does.
	 */
	private void checkUserExistsByEmailOrThrow(String email) {
		if (appUserRepository.existsByEmail(email)) {
			throw new AlreadyExistsException("An account with the email '" + email + "' already exists.");
		}
	}

	/**
	 * Validate the sign-up request and throw a ConflictException if there are any
	 * conflicts (e.g., username or email already exists). <br>
	 * Our logic before sent out only 1 conflict at a time, but now we collect all
	 * conflicts and report them together.
	 * 
	 * @param request
	 */
	private void validateSignUpRequestOrThrow(SignUpRequest request) {
		List<FieldViolation> conflicts = new ArrayList<>();
		if (appUserRepository.existsByUsername(request.getUsername())) {
			conflicts.add(
			      new FieldViolation("username", "The username '" + request.getUsername() + "' is already taken."));
		}
		if (appUserRepository.existsByEmail(request.getEmail())) {
			conflicts.add(new FieldViolation("email",
			      "An account with the email '" + request.getEmail() + "' already exists."));
		}
		if (!conflicts.isEmpty()) {
			throw new ConflictException("That username or email is already taken.", conflicts);
		}
	}

}