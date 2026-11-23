package com.instragram.project.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.mapper.MappingMethods;
import com.instragram.project.model.AppUser;
import com.instragram.project.model.PostImage;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.repository.PostRepository;
import com.instragram.project.security.ratelimit.AuthThrottle;
import com.instragram.project.security.users.AppUserPrincipal;
import com.instragram.project.service.AppUserService;
import com.instragram.project.service.CommentLikeService;
import com.instragram.project.service.CommentReplyLikeService;
import com.instragram.project.service.CommentReplyService;
import com.instragram.project.service.CommentService;
import com.instragram.project.service.FollowService;
import com.instragram.project.service.NotificationService;
import com.instragram.project.service.PostLikeService;
import com.instragram.project.service.PostSaveService;
import com.instragram.project.service.PostService;
import com.instragram.project.service.SearchService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.util.Base64;
import java.util.Date;
import java.util.stream.Stream;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The access rules in {@code SecurityConfig} and the token handling in
 * {@code JwtFilter}, driven through the real controllers (all twelve, so every
 * row hits a real mapping). Services are mocked to answer something harmless;
 * what is under test is whether a request gets through, and how it is turned
 * away when it does not.
 */
@WebMvcTest
class SecurityAccessTest extends WebLayerTestBase {

	private static final String EXPIRED = "Your session has expired. Please log in again.";
	private static final String INVALID = "The provided token is invalid. Please log in again.";
	private static final String GONE = "Your account no longer exists. Please log in again.";
	private static final String AUTH_REQUIRED = "Authentication is required to access this resource.";

	@MockitoBean
	private AppUserService appUserService;
	@MockitoBean
	private AuthThrottle authThrottle;
	@MockitoBean
	private PostService postService;
	@MockitoBean
	private AppUserRepository appUserRepository;
	@MockitoBean
	private CommentService commentService;
	@MockitoBean
	private PostRepository postRepository;
	@MockitoBean
	private MappingMethods mappingMethods;
	@MockitoBean
	private CommentReplyService commentReplyService;
	@MockitoBean
	private CommentLikeService commentLikeService;
	@MockitoBean
	private CommentReplyLikeService commentReplyLikeService;
	@MockitoBean
	private FollowService followService;
	@MockitoBean
	private NotificationService notificationService;
	@MockitoBean
	private PostLikeService postLikeService;
	@MockitoBean
	private PostSaveService postSaveService;
	@MockitoBean
	private SearchService searchService;

	private AppUser alice;

	@BeforeEach
	void setUp() {
		alice = new AppUser();
		alice.setId(7L);
		alice.setUsername("alice001");
		alice.setTokenVersion(0);

		// Harmless answers for the public GETs, so each one returns 200 instead of
		// failing on a null Page or null image bytes. Counts and booleans already
		// default to 0 / false.
		PostImage image = new PostImage();
		image.setImageData(new byte[]{1, 2, 3});
		image.setImageType("image/png");
		when(postService.getPostImage(anyLong())).thenReturn(image);
		when(appUserService.getProfileImageBytes(anyLong())).thenReturn(new byte[]{1, 2, 3});
		when(appUserService.getProfileImageContentType(anyLong())).thenReturn("image/png");
		when(postService.getAllPosts(any(), any())).thenReturn(Page.empty());
		when(postService.getPostsByUsername(any(), any(), any())).thenReturn(Page.empty());
		when(commentService.findByPostId(any(), any(), any())).thenReturn(Page.empty());
		when(commentReplyService.findByCommentId(any(), any(), any())).thenReturn(Page.empty());
		when(searchService.getPostsByDescription(any(), any(), any())).thenReturn(Page.empty());
		when(postRepository.existsById(anyLong())).thenReturn(true);
	}

	private Object[] allControllerDependencies() {
		return new Object[]{appUserService, authThrottle, postService, appUserRepository, commentService,
		      postRepository, mappingMethods, commentReplyService, commentLikeService, commentReplyLikeService,
		      followService, notificationService, postLikeService, postSaveService, searchService};
	}

	private static SecretKey testKey() {
		return Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_JWT_SECRET));
	}

	private static void assertUnauthorizedJson(ResultActions result, String message) throws Exception {
		result.andExpect(status().isUnauthorized())
		      .andExpect(header().string("WWW-Authenticate", "Bearer"))
		      .andExpect(jsonPath("$.success").value(false))
		      .andExpect(jsonPath("$.status").value(401))
		      .andExpect(jsonPath("$.message").value(message));
	}

	// ---------------------------------------------------------------- access map

	/** One row per PUBLIC_GETS pattern, in the same order, with concrete ids. */
	static Stream<String> publicGets() {
		return Stream.of("/api/instagram/users/id/1/profile-image/preview",
		      "/api/instagram/posts",
		      "/api/instagram/posts/get-by-id/1",
		      "/api/instagram/posts/image/1",
		      "/api/instagram/posts/user/alice001",
		      "/api/instagram/posts/user/alice001/count",
		      "/api/instagram/post-likes/post/1/like-count",
		      "/api/instagram/post-saves/post/1/save-count",
		      "/api/instagram/comments/post/1",
		      "/api/instagram/comments/post/1/comment-count",
		      "/api/instagram/comment-likes/comment/1/like-count",
		      "/api/instagram/comment-replies/comment/1",
		      "/api/instagram/comment-replies/comment/1/reply-count",
		      "/api/instagram/comment-reply-likes/comment-reply/1/like-count",
		      "/api/instagram/follows/user/alice001/follower-count",
		      "/api/instagram/follows/user/alice001/following-count",
		      "/api/instagram/searches/search-posts/containing?q=sunset");
	}

	// Access map, public rows: a logged-out visitor reaches every listed GET.
	// Catches a pattern dropped from PUBLIC_GETS (or a typo in one), which would
	// turn profiles, posts and images into 401s for visitors and break every
	// <img src> on the public pages. 200 rather than "not 401", so a 500 thrown
	// on the way would fail the row too.
	@ParameterizedTest
	@MethodSource("publicGets")
	void publicGet_returns200_whenAnonymous(String path) throws Exception {
		// Act + Assert
		mockMvc.perform(get(path)).andExpect(status().isOk());
	}

	/** One protected endpoint per controller. */
	static Stream<Arguments> protectedEndpoints() {
		return Stream.of(Arguments.of(HttpMethod.GET, "/api/instagram/users/id/1"),
		      Arguments.of(HttpMethod.GET, "/api/instagram/posts/excluded"),
		      Arguments.of(HttpMethod.DELETE, "/api/instagram/comments/delete-comment/1"),
		      Arguments.of(HttpMethod.DELETE, "/api/instagram/comment-replies/delete-reply/1"),
		      Arguments.of(HttpMethod.POST, "/api/instagram/post-likes/post/1"),
		      Arguments.of(HttpMethod.POST, "/api/instagram/post-saves/post/1"),
		      Arguments.of(HttpMethod.GET, "/api/instagram/comment-likes/comment/1/is-liked"),
		      Arguments.of(HttpMethod.POST, "/api/instagram/comment-reply-likes/comment-reply/1"),
		      Arguments.of(HttpMethod.POST, "/api/instagram/follows/following/bobby123"),
		      Arguments.of(HttpMethod.GET, "/api/instagram/follow-requests/incoming"),
		      Arguments.of(HttpMethod.GET, "/api/instagram/notifications/unread-count"),
		      Arguments.of(HttpMethod.GET, "/api/instagram/searches/recent"));
	}

	// Access map, protected rows: an anonymous caller is turned away by the filter
	// chain with the app's 401 JSON, and no controller code runs. Several rows sit
	// next to a public pattern on purpose (/users/id/1 vs
	// /users/id/*/profile-image/preview, /posts/excluded vs /posts), so a
	// widened pattern such as "/api/instagram/posts/**" fails here.
	// verifyNoInteractions: the 401 must come before any service, not from one.
	@ParameterizedTest
	@MethodSource("protectedEndpoints")
	void protectedEndpoint_returns401AndSkipsServices_whenAnonymous(HttpMethod method, String path) throws Exception {
		// Act
		ResultActions result = mockMvc.perform(request(method, path));

		// Assert
		assertUnauthorizedJson(result, AUTH_REQUIRED);
		verifyNoInteractions(allControllerDependencies());
	}

	// Default deny (B46): a path no rule mentions needs a token, so a new
	// endpoint is closed until someone opens it on purpose. Catches an
	// anyRequest().permitAll() creeping back in.
	@Test
	void unknownUrl_returns401_whenAnonymous() throws Exception {
		// Act + Assert
		assertUnauthorizedJson(mockMvc.perform(get("/api/instagram/does-not-exist")), AUTH_REQUIRED);
	}

	// Once authenticated, the same unknown path reaches MVC and gets the 404 JSON
	// from the NoResourceFoundException handler. Catches a 401 that would hide a
	// mistyped URL from a logged-in client.
	@Test
	void unknownUrl_returns404_whenAuthenticated() throws Exception {
		// Act + Assert
		mockMvc.perform(get("/api/instagram/does-not-exist").with(user("alice001")))
		       .andExpect(status().isNotFound())
		       .andExpect(jsonPath("$.status").value(404))
		       .andExpect(jsonPath("$.message").value("The URL you are trying to call could not be found."));
	}

	/** Non-GET calls on, or next to, a public GET path. */
	static Stream<Arguments> nonGetOnPublicPaths() {
		return Stream.of(Arguments.of(HttpMethod.DELETE, "/api/instagram/posts/delete/1"),
		      Arguments.of(HttpMethod.POST, "/api/instagram/posts"),
		      Arguments.of(HttpMethod.PUT, "/api/instagram/comments/post/1"),
		      Arguments.of(HttpMethod.DELETE, "/api/instagram/posts/user/alice001"));
	}

	// PUBLIC_GETS is registered for GET only. The same paths with another verb
	// must still need a token: an anonymous caller gets 401, not 405 or a run of
	// the handler. Catches the patterns being registered without HttpMethod.GET.
	@ParameterizedTest
	@MethodSource("nonGetOnPublicPaths")
	void nonGetOnPublicPath_returns401_whenAnonymous(HttpMethod method, String path) throws Exception {
		// Act
		ResultActions result = mockMvc.perform(request(method, path));

		// Assert
		assertUnauthorizedJson(result, AUTH_REQUIRED);
		verifyNoInteractions(allControllerDependencies());
	}

	// httpBasic was removed on purpose (B46): it accepted "Basic user:pass" on
	// every endpoint and so let anyone guess passwords around the login throttle.
	// The header must be ignored: 401, and no user lookup at all (a Basic filter
	// would call loadUserByUsername).
	@Test
	void basicAuthHeader_returns401AndLoadsNoUser_onProtectedPath() throws Exception {
		// Arrange
		String basic = Base64.getEncoder().encodeToString("alice001:password123".getBytes());

		// Act
		ResultActions result = mockMvc.perform(get("/api/instagram/users/me").header("Authorization", "Basic " + basic));

		// Assert
		assertUnauthorizedJson(result, AUTH_REQUIRED);
		verifyNoInteractions(appUserDetailsService, appUserService);
	}

	// ------------------------------------------------------------- token handling

	// The positive path: a token from JwtService for an account that exists and
	// still matches it authenticates the request, and the controller sees the
	// token's username. Catches the filter failing to set the security context.
	@Test
	void validToken_reachesController_asTokenOwner() throws Exception {
		// Arrange
		when(appUserDetailsService.loadUserByUsername("alice001")).thenReturn(new AppUserPrincipal(alice));
		when(followService.getOutgoingRequestsCount("alice001")).thenReturn(3L);
		String token = jwtService.generateToken(alice);

		// Act + Assert
		mockMvc.perform(get("/api/instagram/follow-requests/outgoing/count").header("Authorization", "Bearer " + token))
		       .andExpect(status().isOk())
		       .andExpect(jsonPath("$").value(3));
		verify(followService).getOutgoingRequestsCount("alice001");
	}

	/*
	 * Hand-built, not from JwtService: generateToken always sets a 24-hour expiry,
	 * so the only way to get an expired token is to sign one ourselves. It uses
	 * the base's test key, so the signature is valid and the filter reaches the
	 * expiry check (ExpiredJwtException) instead of failing on the signature.
	 */
	@Test
	void expiredToken_returns401WithSessionExpiredMessage() throws Exception {
		// Arrange
		String expired = Jwts.builder()
		                     .subject("alice001")
		                     .claim("uid", 7L)
		                     .claim("ver", 0)
		                     .issuedAt(new Date(System.currentTimeMillis() - 120_000))
		                     .expiration(new Date(System.currentTimeMillis() - 60_000))
		                     .signWith(testKey())
		                     .compact();

		// Act
		ResultActions result = mockMvc.perform(
		      get("/api/instagram/notifications/unread-count").header("Authorization", "Bearer " + expired));

		// Assert
		assertUnauthorizedJson(result, EXPIRED);
		verifyNoInteractions(appUserDetailsService);
	}

	/**
	 * Tokens that must fail the signature or parsing step. Built with the test key
	 * by hand because each one is broken on purpose:
	 * <ul>
	 * <li>spliced: bob's header and payload with alice's signature, i.e. someone
	 * editing the subject of a token they hold. The signature no longer
	 * matches.</li>
	 * <li>other key: a well-formed token signed with a key the server never
	 * had.</li>
	 * <li>garbage and empty: not a JWT at all (jjwt throws MalformedJwtException
	 * and IllegalArgumentException respectively; the filter catches both).</li>
	 * </ul>
	 */
	static Stream<String> invalidTokens() {
		String alices = Jwts.builder()
		                    .subject("alice001")
		                    .expiration(new Date(System.currentTimeMillis() + 60_000))
		                    .signWith(testKey())
		                    .compact();
		String bobs = Jwts.builder()
		                  .subject("bobby123")
		                  .expiration(new Date(System.currentTimeMillis() + 60_000))
		                  .signWith(testKey())
		                  .compact();
		String[] a = alices.split("\\.");
		String[] b = bobs.split("\\.");
		String spliced = b[0] + "." + b[1] + "." + a[2];

		SecretKey otherKey = Keys.hmacShaKeyFor("a-completely-different-32-byte-key!!".getBytes());
		String otherKeyToken = Jwts.builder()
		                           .subject("alice001")
		                           .expiration(new Date(System.currentTimeMillis() + 60_000))
		                           .signWith(otherKey)
		                           .compact();

		return Stream.of(spliced, otherKeyToken, "not-a-jwt", "");
	}

	// Each broken token is a clean 401 with the "invalid" message, never a 500 and
	// never a pass-through. Catches a JwtException subtype or the
	// IllegalArgumentException escaping the filter's catch blocks.
	@ParameterizedTest
	@MethodSource("invalidTokens")
	void invalidToken_returns401WithInvalidTokenMessage(String token) throws Exception {
		// Act
		ResultActions result = mockMvc.perform(
		      get("/api/instagram/notifications/unread-count").header("Authorization", "Bearer " + token));

		// Assert
		assertUnauthorizedJson(result, INVALID);
		verifyNoInteractions(appUserDetailsService, notificationService);
	}

	// A correctly signed token whose account was deleted. The filter must answer
	// 401 "no longer exists" (the frontend logs out on it) rather than let
	// UsernameNotFoundException bubble up as a 500.
	@Test
	void tokenForDeletedUser_returns401WithAccountGoneMessage() throws Exception {
		// Arrange
		String token = jwtService.generateToken(alice);
		when(appUserDetailsService.loadUserByUsername("alice001"))
		                                                          .thenThrow(new UsernameNotFoundException("gone"));

		// Act
		ResultActions result = mockMvc.perform(
		      get("/api/instagram/notifications/unread-count").header("Authorization", "Bearer " + token));

		// Assert
		assertUnauthorizedJson(result, GONE);
		verifyNoInteractions(notificationService, appUserService);
	}

	/*
	 * A valid signature, but validateToken says no: the password was changed after
	 * the token was issued, so the account's token version moved from 0 to 1
	 * (B19). The filter sets no authentication and lets the request continue, so
	 * the outcome depends on the path. Protected: the entry point's generic 401
	 * (not one of the filter's own messages).
	 */
	@Test
	void staleTokenVersion_returnsEntryPoint401_onProtectedPath() throws Exception {
		// Arrange
		String token = jwtService.generateToken(alice); // ver = 0
		AppUser aliceNow = new AppUser();
		aliceNow.setId(7L);
		aliceNow.setUsername("alice001");
		aliceNow.setTokenVersion(1);
		when(appUserDetailsService.loadUserByUsername("alice001")).thenReturn(new AppUserPrincipal(aliceNow));

		// Act
		ResultActions result = mockMvc.perform(
		      get("/api/instagram/notifications/unread-count").header("Authorization", "Bearer " + token));

		// Assert
		assertUnauthorizedJson(result, AUTH_REQUIRED);
		verifyNoInteractions(notificationService, appUserService);
	}

	// Same stale token on a public GET: the request is served as anonymous, so
	// PostController passes a null viewer to the service. Catches the filter
	// authenticating anyway, which would show a revoked session the private posts
	// its old owner could see.
	@Test
	void staleTokenVersion_isServedAnonymously_onPublicPath() throws Exception {
		// Arrange
		String token = jwtService.generateToken(alice); // ver = 0
		AppUser aliceNow = new AppUser();
		aliceNow.setId(7L);
		aliceNow.setUsername("alice001");
		aliceNow.setTokenVersion(1);
		when(appUserDetailsService.loadUserByUsername("alice001")).thenReturn(new AppUserPrincipal(aliceNow));

		// Act
		mockMvc.perform(get("/api/instagram/posts").header("Authorization", "Bearer " + token))
		       .andExpect(status().isOk());

		// Assert
		verify(postService).getAllPosts(eq(null), any());
	}

	// Observed behaviour, pinned: JwtFilter runs on every path except login and
	// sign-up, so a broken token is rejected even on a public GET that would have
	// answered an anonymous caller. The frontend relies on this 401 to log out on a
	// stale token. If this changes, it changes on purpose.
	@Test
	void garbageToken_returns401_evenOnPublicGet() throws Exception {
		// Act
		ResultActions result = mockMvc.perform(get("/api/instagram/posts").header("Authorization", "Bearer not-a-jwt"));

		// Assert
		assertUnauthorizedJson(result, INVALID);
		verifyNoInteractions(postService);
	}

	/*
	 * shouldNotFilter: login and sign-up skip JwtFilter entirely, so a stale or
	 * broken token still left in the client cannot turn a login or sign-up into a
	 * 401. The garbage Bearer header here would be a 401 on any other path (see
	 * garbageToken_returns401_evenOnPublicGet). Reaching the service is the proof
	 * the request got through.
	 */
	@Test
	void login_reachesController_despiteGarbageBearerHeader() throws Exception {
		// Act
		mockMvc.perform(post("/api/instagram/users/login").header("Authorization", "Bearer not-a-jwt")
		                                                  .contentType(MediaType.APPLICATION_JSON)
		                                                  .content("""
		                                                        {"username": "alice001", "password": "password123"}
		                                                        """))
		       .andExpect(status().isOk());

		// Assert
		verify(appUserService).login(any());
	}

	// Same skip for sign-up: a visitor who once had an account (and a stale token)
	// can still register. See the login test above.
	@Test
	void signUp_reachesController_despiteGarbageBearerHeader() throws Exception {
		// Act
		mockMvc.perform(post("/api/instagram/users/sign-up").header("Authorization", "Bearer not-a-jwt")
		                                                    .contentType(MediaType.APPLICATION_JSON)
		                                                    .content("""
		                                                          {"email": "alice@example.com",
		                                                           "username": "alice001",
		                                                           "password": "password123"}
		                                                          """))
		       .andExpect(status().isCreated());

		// Assert
		verify(appUserService).signUp(any());
	}

	// Login and sign-up are open for POST only. Catches the permitAll rule being
	// widened to every verb on those paths (a GET still needs a token).
	@ParameterizedTest
	@ValueSource(strings = {"/api/instagram/users/login", "/api/instagram/users/sign-up"})
	void authPaths_returns401_forGetWhenAnonymous(String path) throws Exception {
		// Act + Assert
		assertUnauthorizedJson(mockMvc.perform(get(path)), AUTH_REQUIRED);
	}

	// ---------------------------------------------------------------------- CORS

	// A preflight from the dev frontend gets the origin echoed back with
	// credentials allowed, so the browser lets the real request carry the token.
	// It targets a protected path: a preflight has no token, so this also catches
	// CORS running after authentication (the preflight would get 401).
	@Test
	void preflight_allowsConfiguredOriginWithCredentials() throws Exception {
		// Act + Assert
		mockMvc.perform(options("/api/instagram/notifications").header("Origin", "http://localhost:5173")
		                                                       .header("Access-Control-Request-Method", "PUT"))
		       .andExpect(status().isOk())
		       .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
		       .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
	}

	// "Exact origins only" (corsConfigurationSource): any other site is refused
	// and gets no allow-origin header. Catches a "*" pattern with credentials,
	// which would echo every caller's origin and let any website read API
	// responses in a logged-in browser.
	@Test
	void preflight_rejectsUnknownOrigin() throws Exception {
		// Act + Assert
		mockMvc.perform(options("/api/instagram/notifications").header("Origin", "https://evil.example")
		                                                       .header("Access-Control-Request-Method", "GET"))
		       .andExpect(status().isForbidden())
		       .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
	}
}
