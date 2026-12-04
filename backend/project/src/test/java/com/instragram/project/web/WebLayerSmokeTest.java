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

	// The app's entry point answers anonymous callers with 401 + Bearer and the
	// ApiResponse JSON; Boot's default chain gives a bare 403. Fails if the
	// base's @Import stops being inherited.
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

	// A disallowed ?sort= is a 400 before the handler runs. Catches the slice not
	// registering SortWhitelistInterceptor, which would make every controller's
	// sort case test nothing.
	@Test
	void sortWhitelist_returns400_whenSortFieldIsNotAllowed() throws Exception {
		// Act + Assert
		mockMvc.perform(get("/api/instagram/notifications").param("sort", "password").with(user("alice001")))
		      .andExpect(status().isBadRequest())
		      .andExpect(jsonPath("$.status").value(400));

		verifyNoInteractions(appUserService, notificationService);
	}
}
