package com.instragram.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.security.request.LoginRequest;
import com.instragram.project.dto.security.request.SignUpRequest;
import com.instragram.project.dto.security.response.LoginResponse;
import com.instragram.project.dto.user.response.SignUpResponse;
import com.instragram.project.enums.AccountStatus;
import com.instragram.project.exception.AlreadyExistsException;
import com.instragram.project.exception.ConflictException;
import com.instragram.project.exception.ForbiddenException;
import com.instragram.project.exception.NotFoundException;
import com.instragram.project.exception.UnauthorizedException;
import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.ProfilePicture;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.ProfilePictureRepository;
import com.instragram.project.security.jwt.JwtService;
import com.instragram.project.security.users.AppUserPrincipal;
import com.instragram.project.utils.FieldViolation;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
public class AppUserServiceTest {

	@Mock
	AppUserRepository appUserRepository;
	@Mock
	FollowService followService;

	@InjectMocks
	AppUserService appUserService;

	@Mock
	ProfilePictureRepository profilePictureRepository;

	@Mock
	PasswordEncoder encoder;

	@Mock
	AuthenticationManager authenticationManager;

	@Mock
	JwtService jwtService;

	@Mock
	MappingMethods mappingMethods;

	// =================================================================
	// ==================== TOGGLE ACCOUNT STATUS ======================
	// =================================================================
	@Test
	void toggleAccountStatus_returnsPrivate_whenUserIsPublic() {
		// Arrange
		AppUser ali = new AppUser();
		ali.setUsername("ali");
		ali.setAccountStatus(AccountStatus.PUBLIC);

		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));

		// Act
		AccountStatus changedStatus = appUserService.toggleAccountStatus("ali");

		// Assert
		assertEquals(AccountStatus.PRIVATE, changedStatus);
		verify(appUserRepository).save(ali);
		verifyNoInteractions(followService);
	}

	@Test
	void toggleAccountStatus_returnsPublicAndAcceptsPendingRequests_whenUserIsPrivate() {
		// Arrange
		AppUser ali = new AppUser();
		ali.setUsername("ali");
		ali.setAccountStatus(AccountStatus.PRIVATE);
		when(appUserRepository.findByUsername("ali")).thenReturn(Optional.of(ali));

		// Act
		AccountStatus changedStatus = appUserService.toggleAccountStatus("ali");

		// Assert
		assertEquals(AccountStatus.PUBLIC, changedStatus);
		verify(appUserRepository).save(ali);
		verify(followService).acceptAllPendingRequests(ali);
	}

	@Test
	void toggleAccountStatus_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("xd")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.toggleAccountStatus("xd"));
		verify(appUserRepository, never()).save(any());
		verifyNoInteractions(followService);
	}

	// =================================================================
	// ====================== IMAGE CONTENT TYPE =======================
	// =================================================================
	@Test
	void getProfileImageContentType_returnsStoredType_whenPictureExists() {
		// Arrange
		ProfilePicture picture = new ProfilePicture();
		picture.setImageType("image/png");
		when(profilePictureRepository.findByAppUserId(7L)).thenReturn(Optional.of(picture));

		// Act
		String contentType = appUserService.getProfileImageContentType(7L);

		// Assert
		assertEquals("image/png", contentType);
	}

	@Test
	void getProfileImageContentType_returnsOctetStream_whenNoPictureExists() {
		// Arrange
		when(profilePictureRepository.findByAppUserId(8L)).thenReturn(Optional.empty());

		// Act
		String contentType = appUserService.getProfileImageContentType(8L);

		// Assert
		assertEquals(MediaType.APPLICATION_OCTET_STREAM_VALUE, contentType);
	}

	@Test
	void getProfileImageContentType_returnsOctetStream_whenPictureHasNoType() {
		// Arrange
		ProfilePicture picture = new ProfilePicture(); // imageType never set, so it's null
		when(profilePictureRepository.findByAppUserId(9L)).thenReturn(Optional.of(picture));

		// Act
		String contentType = appUserService.getProfileImageContentType(9L);

		// Assert
		assertEquals(MediaType.APPLICATION_OCTET_STREAM_VALUE, contentType);
	}

	// =================================================================
	// ========================== DELETE USER ==========================
	// =================================================================
	@Test
	void deleteUser_deletesUser_whenUserPassesCorrectPassword() {
		// Arrange
		AppUser john = new AppUser();
		john.setUsername("john");
		john.setPassword("hashed");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("password123", "hashed")).thenReturn(true);

		// Act
		appUserService.deleteUser("john", "password123");

		// Assert
		verify(appUserRepository).delete(john);
	}

	@Test
	void deleteUser_throwsForbidden_whenUserPassesIncorrectPassword() {
		// Arrange
		AppUser john = new AppUser();
		john.setUsername("john");
		john.setPassword("hashed");
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.of(john));
		when(encoder.matches("wrong-password", "hashed")).thenReturn(false);

		// Act + Assert
		assertThrows(ForbiddenException.class, () -> appUserService.deleteUser("john", "wrong-password"));

		verify(appUserRepository, never()).delete(any());
	}

	@Test
	void deleteUser_throwsNotFound_whenUserDoesNotExist() {
		// Arrange
		when(appUserRepository.findByUsername("john")).thenReturn(Optional.empty());

		// Act + Assert
		assertThrows(NotFoundException.class, () -> appUserService.deleteUser("john", "whatever"));
		verifyNoInteractions(encoder);
		verify(appUserRepository, never()).delete(any());
	}

	// =================================================================
	// ============================= LOGIN =============================
	// =================================================================
	@Test
	void loginUser_userLogsIn_whenCredentialsAreCorrect() {
		// Arrange
		AppUser john = new AppUser();
		john.setUsername("john");
		AppUserPrincipal principal = new AppUserPrincipal(john);
		Authentication authenticated = new UsernamePasswordAuthenticationToken(principal, null);

		when(authenticationManager.authenticate(
		      new UsernamePasswordAuthenticationToken("john", "password123"))).thenReturn(authenticated);
		when(jwtService.generateToken(john)).thenReturn("fake-jwt");

		// Act
		LoginResponse result = appUserService.login(new LoginRequest("john", "password123"));

		// Assert
		assertEquals("john", result.getUsername());
		assertEquals("fake-jwt", result.getToken());
	}

	@Test
	void loginUser_userLoginFails_whenCredentialsAreIncorrect() {
		// Arrange
		AppUser john = new AppUser();
		john.setUsername("john");
		when(authenticationManager.authenticate(
		      new UsernamePasswordAuthenticationToken("john", "password123"))).thenThrow(
		            new BadCredentialsException("Bad credentials"));

		// Act + Assert
		assertThrows(UnauthorizedException.class, () -> appUserService.login(new LoginRequest("john", "password123")));
	}

	// =================================================================
	// ============================ Sign Up ============================
	// =================================================================
	@Test
	void signUpUser_userSignUpSuccess_whenUsernameAndEmailAreUnique() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		AppUser john = new AppUser(); // what the mapper builds (no id yet)
		AppUser saved = new AppUser(); // what the DB hands back (has an id)
		saved.setId(1L);
		SignUpResponse response = new SignUpResponse();
		when(appUserRepository.existsByUsername("john")).thenReturn(false);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(false);
		when(mappingMethods.convertSignUpRequestToAppUserEntity(request)).thenReturn(john);
		when(appUserRepository.saveAndFlush(john)).thenReturn(saved);
		when(mappingMethods.convertAppUserEntityToSignUpResponse(saved)).thenReturn(response);

		// Act
		SignUpResponse result = appUserService.signUp(request);

		// Assert
		assertSame(response, result);
	}

	@Test
	void signUpUser_userSignUpFailure_whenUsernameAndEmailAreNotUnique() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		when(appUserRepository.existsByUsername("john")).thenReturn(true);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(true);

		// Act
		ConflictException e = assertThrows(ConflictException.class, () -> appUserService.signUp(request));
		// Assert
		List<FieldViolation> violations = e.getViolations();
		assertEquals(2, violations.size());
		assertEquals("username", violations.get(0).getField());
		assertEquals("email", violations.get(1).getField());

		verify(appUserRepository, never()).saveAndFlush(any());
		verifyNoInteractions(mappingMethods);
	}

	@Test
	void signUpUser_userSignUpFailure_whenUsernameIsNotUnique() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		when(appUserRepository.existsByUsername("john")).thenReturn(true);

		// Act
		ConflictException e = assertThrows(ConflictException.class, () -> appUserService.signUp(request));
		// Assert
		List<FieldViolation> violations = e.getViolations();
		assertEquals(1, violations.size());
		assertEquals("username", violations.get(0).getField());

		verify(appUserRepository, never()).saveAndFlush(any());
		verifyNoInteractions(mappingMethods);
	}

	@Test
	void signUp_throwsAlreadyExists_whenUniqueConstraintFailsOnSave() {
		// Arrange: the checks pass, but another request inserted "john" in between
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		AppUser john = new AppUser();
		when(appUserRepository.existsByUsername("john")).thenReturn(false);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(false);
		when(mappingMethods.convertSignUpRequestToAppUserEntity(request)).thenReturn(john);

		SQLException duplicate = new SQLException("duplicate key", "23505");
		when(appUserRepository.saveAndFlush(john)).thenThrow(
		      new DataIntegrityViolationException("insert failed", duplicate));

		// Act + Assert
		assertThrows(AlreadyExistsException.class, () -> appUserService.signUp(request));
	}

	@Test
	void signUp_rethrowsOriginal_whenSaveFailsForAnotherIntegrityReason() {
		// Arrange: a foreign key violation (23503) is not "already taken" and must
		// not be reported as one
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		AppUser john = new AppUser();
		when(appUserRepository.existsByUsername("john")).thenReturn(false);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(false);
		when(mappingMethods.convertSignUpRequestToAppUserEntity(request)).thenReturn(john);

		SQLException fkError = new SQLException("fk violation", "23503");
		DataIntegrityViolationException original = new DataIntegrityViolationException("insert failed", fkError);
		when(appUserRepository.saveAndFlush(john)).thenThrow(original);

		// Act
		DataIntegrityViolationException e = assertThrows(DataIntegrityViolationException.class,
		      () -> appUserService.signUp(request));

		// Assert: passed through untouched, not wrapped
		assertSame(original, e);
	}

	@Test
	void signUp_throwsConflictOnEmailOnly_whenOnlyEmailIsTaken() {
		// Arrange
		SignUpRequest request = new SignUpRequest("john@email.com", "john", "password123");
		when(appUserRepository.existsByUsername("john")).thenReturn(false);
		when(appUserRepository.existsByEmail("john@email.com")).thenReturn(true);

		// Act
		ConflictException e = assertThrows(ConflictException.class, () -> appUserService.signUp(request));

		// Assert
		List<FieldViolation> violations = e.getViolations();
		assertEquals(1, violations.size());
		assertEquals("email", violations.get(0).getField());

		verify(appUserRepository, never()).saveAndFlush(any());
		verifyNoInteractions(mappingMethods);
	}
}
