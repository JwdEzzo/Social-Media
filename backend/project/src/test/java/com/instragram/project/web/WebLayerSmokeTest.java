package com.instragram.project.web;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.controller.NotificationController;
import com.instragram.project.service.AppUserService;
import com.instragram.project.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Proves the slice set up by {@link WebLayerTestBase} is the production one:
 * the context starts, the app's own security chain answers, and the sort
 * whitelist interceptor is registered.
 */
@WebMvcTest(NotificationController.class)
class WebLayerSmokeTest extends WebLayerTestBase {

	@MockitoBean
	private NotificationService notificationService;

	@MockitoBean
	private AppUserService appUserService;

	// The app's entry point answers an anonymous caller with 401 + "Bearer" and
	// the ApiResponse JSON. Spring Boot's default chain would give a bare 403 (or
	// a Basic challenge), so this fails if SecurityConfig is not loaded, e.g. if
	// the base's @Import stopped being inherited.
	@Test
	void protectedPath_returns401WithBearerChallenge_whenAnonymous() throws Exception {
		// Act + Assert
		mockMvc.perform(get("/api/instagram/notifications"))
		       .andExpect(status().isUnauthorized())
		       .andExpect(header().string("WWW-Authenticate", "Bearer"))
		       .andExpect(jsonPath("$.success").value(false))
		       .andExpect(jsonPath("$.status").value(401))
		       .andExpect(jsonPath("$.message").value("Authentication is required to access this resource."));
	}

	// A disallowed ?sort= is refused before the handler runs. Catches the slice
	// (or WebMvcConfig) not registering SortWhitelistInterceptor, which would let
	// every controller test's sort-whitelist case silently test nothing.
	// verifyNoInteractions: the 400 must come before the controller looks up the
	// caller's id.
	@Test
	void sortWhitelist_returns400_whenSortFieldIsNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get("/api/instagram/notifications").param("sort", "password").with(user("alice001")))
		       .andExpect(status().isBadRequest())
		       .andExpect(jsonPath("$.status").value(400));

		verifyNoInteractions(appUserService, notificationService);
	}
}
