package com.instragram.project.web;

import com.instragram.project.configuration.SecurityConfig;
import com.instragram.project.security.jwt.JwtService;
import com.instragram.project.security.users.AppUserDetailsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base for the @WebMvcTest slices. Imports the real SecurityConfig and
 * JwtService (with a fixed key tests can forge tokens with); without them the
 * slice uses Boot's default security.
 */
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = {"jwt.secret=" + WebLayerTestBase.TEST_JWT_SECRET,
      "logging.level.org.springframework.security=INFO"})
public abstract class WebLayerTestBase {

	/** Base64 of "web-layer-tests-only-signing-key!". Test-only. */
	protected static final String TEST_JWT_SECRET = "d2ViLWxheWVyLXRlc3RzLW9ubHktc2lnbmluZy1rZXkh";

	@Autowired
	protected MockMvc mockMvc;

	@Autowired
	protected JwtService jwtService;

	@MockitoBean
	protected AppUserDetailsService appUserDetailsService;
}
