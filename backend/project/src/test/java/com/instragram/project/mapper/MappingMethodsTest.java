package com.instragram.project.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.Mockito.when;

import com.instragram.project.dto.security.request.SignUpRequest;
import com.instragram.project.dto.user.response.SignUpResponse;
import com.instragram.project.model.AppUser;
import com.instragram.project.repository.CommentRepository;
import com.instragram.project.repository.PostRepository;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

// The service tests mock MappingMethods, so this is the only place its real
// code runs. Here MappingMethods is real and its dependencies are the fakes.
@ExtendWith(MockitoExtension.class)
class MappingMethodsTest {

	@Mock
	PasswordEncoder encoder;
	@Mock
	PostRepository postRepository;
	@Mock
	CommentRepository commentRepository;

	@InjectMocks
	MappingMethods mappingMethods;

	@Test
	void convertSignUpRequestToAppUserEntity_storesHashedPassword() {
		// Arrange
		when(encoder.encode("password123")).thenReturn("hashed");

		// Act
		AppUser user = mappingMethods
		                             .convertSignUpRequestToAppUserEntity(
		                                   new SignUpRequest("john@email.com", "john", "password123"));

		// Assert
		assertEquals("hashed", user.getPassword());
		assertNotEquals("password123", user.getPassword(), "the raw password must never be stored");
		assertEquals("john", user.getUsername());
		assertEquals("john@email.com", user.getEmail());
	}

	@Test
	void convertAppUserEntityToSignUpResponse_copiesPublicFields() {
		// Arrange
		LocalDateTime createdAt = LocalDateTime.of(2026, 11, 21, 12, 0);
		AppUser saved = new AppUser();
		saved.setId(1L);
		saved.setUsername("john");
		saved.setEmail("john@email.com");
		saved.setPassword("hashed");
		saved.setCreatedAt(createdAt);

		// Act
		SignUpResponse response = mappingMethods.convertAppUserEntityToSignUpResponse(saved);

		// Assert
		assertEquals(1L, response.getId());
		assertEquals("john", response.getUsername());
		assertEquals("john@email.com", response.getEmail());
		assertEquals(createdAt, response.getCreatedAt());
	}
}
