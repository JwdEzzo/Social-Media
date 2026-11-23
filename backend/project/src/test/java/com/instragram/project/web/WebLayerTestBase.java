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
 * Base for the {@code @WebMvcTest} slice tests. Each subclass is
 * {@code @WebMvcTest(SomeController.class)} and declares a {@code @MockitoBean}
 * for every constructor dependency of that controller. No datasource, JPA or
 * Docker: the slice starts only the MVC layer.
 *
 * <p>
 * <b>The real security chain.</b> Without help, the slice falls back to Spring
 * Boot's default security (HTTP Basic, a bare 403 for anonymous callers), and
 * every access-rule test would pass against the wrong configuration. So:
 * <ul>
 * <li>{@code @Import(SecurityConfig.class)} brings in the app's filter chain,
 * entry point and CORS source. The slice does not component-scan
 * {@code @Configuration} classes, so it would not find it alone.</li>
 * <li>{@code @Import(JwtService.class)}: the real service, so tokens are signed
 * and parsed exactly as in production. {@code JwtFilter} is a servlet
 * {@code Filter}, which the slice includes by itself; it needs this service and
 * a {@code UserDetailsService}.</li>
 * <li>{@link #appUserDetailsService} is mocked. It is both
 * {@code SecurityConfig}'s dependency and {@code JwtFilter}'s
 * {@code UserDetailsService}, and the real one needs the repository.</li>
 * <li>{@code WebMvcConfig} and {@code SortWhitelistInterceptor} are a
 * {@code WebMvcConfigurer} and a {@code HandlerInterceptor}, which the slice
 * includes too, so a disallowed {@code ?sort=} answers 400 here as in
 * production. {@code GlobalExceptionHandler} is included as a
 * {@code @RestControllerAdvice}.</li>
 * </ul>
 * {@code @Import} and {@code @TestPropertySource} on this abstract class are
 * picked up by every subclass; {@code WebLayerSmokeTest} fails (403 instead of
 * 401) if that ever stops being true.
 *
 * <p>
 * <b>The test key.</b> {@code jwt.secret} is fixed to {@link #TEST_JWT_SECRET}
 * (base64 of 33 ASCII bytes, over the 32-byte HS256 minimum), so the tests do
 * not depend on a {@code JWT_SECRET} env var and the security tests can forge
 * expired or tampered tokens with the very key the filter verifies against.
 * The security DEBUG logging that {@code application.properties} turns on is
 * lowered to INFO; it logs every filter decision and floods the output.
 *
 * <p>
 * <b>Two ways of authenticating.</b>
 * <ul>
 * <li>Controller tests use {@code .with(user("alice001"))}. Every controller
 * reads the caller only through {@code authentication.getName()}, so a plain
 * {@code User} principal is enough. That post-processor puts the
 * authentication straight into the security context: {@code JwtFilter} then
 * sees no {@code Authorization} header and lets the request through. A request
 * without it is anonymous.</li>
 * <li>Security tests send a real {@code Authorization: Bearer ...} header built
 * with {@link JwtService#generateToken}, and stub
 * {@code appUserDetailsService.loadUserByUsername} to return an
 * {@code AppUserPrincipal} for that user. It is the only way to run the
 * filter's own parsing, lookup and validation.</li>
 * </ul>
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
