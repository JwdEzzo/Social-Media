package com.instragram.project.integration;

import com.instragram.project.enums.AccountStatus;
import com.instragram.project.model.AppUser;
import com.instragram.project.repository.AppUserRepository;
import com.instragram.project.security.jwt.JwtService;
import com.instragram.project.support.SharedPostgres;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Shared setup for the flow tests: the whole application ({@code @SpringBootTest}), real HTTP
 * requests through {@link MockMvc} with real JWTs, and the shared Postgres from
 * {@link SharedPostgres}. Each layer already has its own tests with the layers below it mocked;
 * these cover only what happens where the layers meet (transactions, the security chain against
 * real accounts, privacy through the real endpoints, delete ordering, multi-step stories).
 *
 * <p>
 * <b>One context for every class.</b> Every subclass must run with exactly this configuration. A
 * per-class {@code @MockitoBean}, {@code @TestPropertySource} or extra property builds a second
 * application context and pays a second startup. Nothing is mocked here; a case that needs a mock
 * belongs in a lower layer.
 *
 * <p>
 * <b>Properties.</b> The schema properties come from {@code schema-test.properties}, shared with
 * {@code RepositoryTestBase}: both contexts run {@code create-drop} against the same database, so
 * they must build the same schema. On top of that: a fixed {@code jwt.secret}, so the tests don't
 * depend on the {@code JWT_SECRET} env var; Spring Security logging at INFO (the main properties
 * set DEBUG, which logs every filter of every request); and the {@code test} profile, so a
 * {@code SPRING_PROFILES_ACTIVE=dev} or {@code prod} left in the shell or IDE can't switch on
 * {@code DataInitialization}'s seed data ({@code @Profile("dev")}) or the prod overrides.
 *
 * <p>
 * <b>No {@code @Transactional} on the tests.</b> A test transaction would wrap the services' own
 * transactions, so their commits and persistence-context behaviour (the very thing these tests
 * exist to see) would be hidden by a rollback at the end. Instead {@link #truncateAllTables()}
 * empties every table <i>before</i> each test, so a crashed test can't leak rows into the next
 * one. The table list is read from {@code information_schema}, so a new entity is covered without
 * touching this class. {@code RESTART IDENTITY} makes ids repeatable, but tests still read ids from
 * responses or fixtures and never assume a value.
 *
 * <p>
 * <b>Writes through {@link #jdbc} need a transaction.</b> The main properties set
 * {@code spring.datasource.hikari.auto-commit=false}. A bare {@code JdbcTemplate} statement then
 * runs in a transaction nobody commits, and Hikari rolls it back when the connection goes back to
 * the pool. Reads are fine; writes go through {@link #tx}.
 *
 * <p>
 * <b>The login throttle.</b> {@code AuthThrottle} is an in-memory singleton that lives as long as
 * the cached context: 10 sign-ups and 30 login attempts per IP per 15 minutes, and 5 failures per
 * IP + username. MockMvc sends every request from {@code 127.0.0.1}, so signing users up over HTTP
 * across the suite would start answering 429 after the tenth. So:
 * <ul>
 * <li>fixture users ({@link #givenUser}, {@link #givenPrivateUser}) are saved through
 * {@link AppUserRepository} with an encoded password, and their token comes straight from
 * {@link JwtService#generateToken}. Most flows start this way;</li>
 * <li>tests that are <i>about</i> sign-up or login go over HTTP from their own address,
 * {@code .with(fromIp(nextIp()))}, so no two tests share a throttle bucket.</li>
 * </ul>
 */
@SpringBootTest(properties = { //
      // base64 of 32 fixed bytes; test-only, signs nothing outside this JVM
      "jwt.secret=aW50ZWdyYXRpb24tdGVzdC1zZWNyZXQtMzItYnl0ZXMhIQ==", //
      "logging.level.org.springframework.security=INFO" //
})
@TestPropertySource(locations = "classpath:schema-test.properties")
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestBase {

	/** The JVM-wide container; see {@link SharedPostgres} for why it is wired this way. */
	@ServiceConnection
	static final PostgreSQLContainer<?> POSTGRES = SharedPostgres.POSTGRES;

	/** The password every fixture user has, for tests that log a fixture user in over HTTP. */
	protected static final String PASSWORD = "password123";

	private static final AtomicInteger IP_COUNTER = new AtomicInteger();

	/**
	 * BCrypt at strength 12 costs about a quarter of a second per hash. Every fixture user shares
	 * {@link #PASSWORD}, so it is hashed once per JVM and reused.
	 */
	private static String encodedPassword;

	@Autowired
	protected MockMvc mvc;

	/** For checking rows the API doesn't expose (counts after a delete, timestamps, notifications). */
	@Autowired
	protected JdbcTemplate jdbc;

	/** For the few test-side writes; see the class Javadoc on auto-commit. */
	@Autowired
	protected TransactionTemplate tx;

	@Autowired
	protected AppUserRepository appUserRepository;

	@Autowired
	protected JwtService jwtService;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@BeforeEach
	void truncateAllTables() {
		List<String> tables = jdbc.queryForList("""
		      SELECT quote_ident(table_name) FROM information_schema.tables
		      WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
		      """, String.class);
		tx.executeWithoutResult(status -> jdbc.execute(
		      "TRUNCATE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE"));
	}

	/**
	 * Saves a PUBLIC user with password {@link #PASSWORD}. The username must be 8+ characters
	 * ({@code @Size(min = 8)} on AppUser); the email is derived from it.
	 */
	protected AppUser givenUser(String username) {
		return givenUser(username, username + "@test.local");
	}

	/** {@link #givenUser(String)} with an explicit email, for a second account reusing a name. */
	protected AppUser givenUser(String username, String email) {
		if (encodedPassword == null) {
			encodedPassword = passwordEncoder.encode(PASSWORD);
		}
		AppUser user = new AppUser();
		user.setUsername(username);
		user.setEmail(email);
		user.setPassword(encodedPassword);
		return appUserRepository.save(user);
	}

	/**
	 * Saves a PRIVATE user. Two saves because AppUser's {@code @PrePersist} forces PUBLIC on
	 * insert.
	 */
	protected AppUser givenPrivateUser(String username) {
		AppUser user = givenUser(username);
		user.setAccountStatus(AccountStatus.PRIVATE);
		return appUserRepository.save(user);
	}

	/**
	 * The {@code Authorization} header value for {@code user}. Signed with the user's current token
	 * version, so it is valid until the version is bumped (credentials change) or the account goes.
	 */
	protected String bearer(AppUser user) {
		return "Bearer " + jwtService.generateToken(user);
	}

	/** A remote address no other request in this JVM has used, for a fresh throttle bucket. */
	protected static String nextIp() {
		int n = IP_COUNTER.incrementAndGet();
		return "10.0." + (n / 250) + "." + (n % 250 + 1);
	}

	/** Sends the request from {@code ip} instead of MockMvc's fixed {@code 127.0.0.1}. */
	protected static RequestPostProcessor fromIp(String ip) {
		return request -> {
			request.setRemoteAddr(ip);
			return request;
		};
	}
}
