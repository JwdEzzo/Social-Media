package com.instragram.project.configuration;

import com.instragram.project.exception.UnauthorizedException;
import com.instragram.project.security.jwt.JwtFilter;
import com.instragram.project.security.users.AppUserDetailsService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity(prePostEnabled = true)
public class SecurityConfig {

	private final AppUserDetailsService appUserDetailsService;
	private final JwtFilter jwtFilter;
	private final List<String> allowedOrigins;
	private final HandlerExceptionResolver handlerExceptionResolver;

	/**
	 * @param allowedOrigins app.cors.allowed-origins: the exact frontend origins
	 *                       (scheme://host:port) that may call the API from a
	 *                       browser.
	 */
	public SecurityConfig(AppUserDetailsService appUserDetailsService, JwtFilter jwtFilter,
	      @Value("${app.cors.allowed-origins}") List<String> allowedOrigins,
	      @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver) {
		this.appUserDetailsService = appUserDetailsService;
		this.jwtFilter = jwtFilter;
		this.allowedOrigins = allowedOrigins;
		this.handlerExceptionResolver = handlerExceptionResolver;
	}

	/**
	 * GET endpoints a logged-out visitor may call: public profiles, posts, comments
	 * and their counts, and the images that {@code <img src>} loads without a
	 * token. Everything not listed here (or in the chain below) needs a valid JWT,
	 * so a new endpoint is closed until it is added on purpose. Method security
	 * still applies on top: a listed path with {@code @PreAuthorize} keeps it.
	 */
	private static final String[] PUBLIC_GETS = {
	      "/api/instagram/users/id/*/profile-image/preview",
	      "/api/instagram/posts",
	      "/api/instagram/posts/get-by-id/*",
	      "/api/instagram/posts/image/*",
	      "/api/instagram/posts/user/*",
	      "/api/instagram/posts/user/*/count",
	      "/api/instagram/post-likes/post/*/like-count",
	      "/api/instagram/post-saves/post/*/save-count",
	      "/api/instagram/comments/post/*",
	      "/api/instagram/comments/post/*/comment-count",
	      "/api/instagram/comment-likes/comment/*/like-count",
	      "/api/instagram/comment-replies/comment/*",
	      "/api/instagram/comment-replies/comment/*/reply-count",
	      "/api/instagram/comment-reply-likes/comment-reply/*/like-count",
	      "/api/instagram/follows/user/*/follower-count",
	      "/api/instagram/follows/user/*/following-count",
	      "/api/instagram/searches/search-posts/containing"};

	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		return http.csrf(customizer -> customizer.disable())
		           .cors(cors -> cors.configurationSource(corsConfigurationSource()))
		           .authorizeHttpRequests(request -> request
		                                                    .requestMatchers(HttpMethod.POST,
		                                                          "/api/instagram/users/login",
		                                                          "/api/instagram/users/sign-up")
		                                                    .permitAll()
		                                                    .requestMatchers(HttpMethod.GET, PUBLIC_GETS)
		                                                    .permitAll()
		                                                    .requestMatchers("/error")
		                                                    .permitAll()
		                                                    .anyRequest()
		                                                    .authenticated())
		           // No httpBasic: it accepted "Authorization: Basic user:pass" on every
		           // endpoint, a way to guess passwords that skips the login rate limit
		           .exceptionHandling(ex -> ex.authenticationEntryPoint(this::rejectUnauthenticated))
		           .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
		           .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class)
		           .build();
	}

	/**
	 * A request without a valid JWT reached a protected route. Answered through
	 * GlobalExceptionHandler like JwtFilter's rejections, so it is the same 401
	 * JSON (with {@code WWW-Authenticate: Bearer}) the frontend logs out on.
	 * Without this, Spring's default would be a bare 403.
	 */
	private void rejectUnauthenticated(HttpServletRequest request, HttpServletResponse response,
	      AuthenticationException ex) {
		handlerExceptionResolver.resolveException(request, response, null,
		      new UnauthorizedException("Authentication is required to access this resource."));
	}

	@Bean
	public AuthenticationManager customAuthenticationManager() {
		return new ProviderManager(appUserAuthenticationProvider());
	}

	@SuppressWarnings("deprecation")
	@Bean
	public AuthenticationProvider appUserAuthenticationProvider() {
		DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
		provider.setPasswordEncoder(passwordEncoder());
		provider.setUserDetailsService(appUserDetailsService);
		return provider;
	}

	@Bean
	public CorsConfigurationSource corsConfigurationSource() {
		CorsConfiguration configuration = new CorsConfiguration();
		// Exact origins only. A "*" pattern with credentials echoes back any caller's
		// origin, so every website could read API responses in a logged-in browser.
		configuration.setAllowedOrigins(allowedOrigins);
		configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
		configuration.setAllowedHeaders(Arrays.asList("*"));
		configuration.setAllowCredentials(true);

		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", configuration);
		return source;
	}

	@Bean
	public PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder(12);
	}

}