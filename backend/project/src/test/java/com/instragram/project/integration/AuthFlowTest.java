package com.instragram.project.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.instragram.project.model.AppUser;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The account and token lifecycle against real accounts: sign-up, login, credential changes and
 * deletion, and the login throttle.
 *
 * <p>
 * {@code JwtServiceTest} proves {@code validateToken} compares the subject, the user id and the
 * token version; {@code SecurityAccessTest} proves the filter's reactions with a mocked
 * {@code UserDetailsService}; {@code AppUserServiceTest} proves the version bump with a mocked
 * repository. None of them can see whether the bump actually reaches the row that the next
 * request's filter loads, which is what these flows check.
 */
class AuthFlowTest extends IntegrationTestBase {

	private static final String USERS = "/api/instagram/users";

	/**
	 * The story the app starts with: a new account can sign up, log in and use its token.
	 * Catches a sign-up that stores the password unencoded (login would then fail, since the
	 * provider compares BCrypt hashes) or a login token the filter does not accept.
	 *
	 * <p>
	 * Over HTTP from its own address because sign-up and login are what is being tested; fixture
	 * users would skip both. The DB check follows because no response shows the stored password.
	 */
	@Test
	void signUp_thenLogIn_thenMeReturnsThatAccount() throws Exception {
		String ip = nextIp();

		// step: sign up
		mvc.perform(post(USERS + "/sign-up").with(fromIp(ip))
		                                    .contentType(MediaType.APPLICATION_JSON)
		                                    .content("""
		                                          {"email": "newuser1@test.local",
		                                           "username": "newuser01",
		                                           "password": "secret123"}
		                                          """))
		   .andExpect(status().isCreated())
		   .andExpect(jsonPath("$.username").value("newuser01"))
		   .andExpect(jsonPath("$.email").value("newuser1@test.local"));

		// step: log in
		String token = tokenFrom(login(ip, "newuser01", "secret123").andExpect(status().isOk())
		                                                            .andExpect(
		                                                                  jsonPath("$.username").value("newuser01")));

		// step: the token works
		mvc.perform(get(USERS + "/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
		   .andExpect(status().isOk())
		   .andExpect(jsonPath("$.username").value("newuser01"))
		   .andExpect(jsonPath("$.email").value("newuser1@test.local"));

		String stored = jdbc.queryForObject("SELECT password FROM app_users WHERE username = 'newuser01'", String.class);
		assertThat(stored).isNotEqualTo("secret123").startsWith("$2");
	}

	/**
	 * A password change logs out every other session: the old token gives 401 on the very next
	 * request, the token from the response works, and only the new password logs in. Catches a
	 * service that forgets {@code tokenVersion + 1}, or bumps it on the entity without saving, so
	 * a stolen token would survive the password reset meant to kill it.
	 *
	 * <p>
	 * <b>Why the whole stack.</b> {@code AppUserServiceTest} sees the bump on a mocked repository's
	 * argument; {@code SecurityAccessTest} feeds the filter a hand-built principal. Only here does
	 * the filter load the row the service just wrote and compare its {@code token_version} with the
	 * token's {@code ver} claim. The 401 for the old token is the entry point's ("Authentication is
	 * required..."): the filter finds the account but {@code validateToken} fails, so the request
	 * goes on unauthenticated and {@code SecurityConfig.rejectUnauthenticated} answers.
	 */
	@Test
	void passwordChange_revokesOldToken_andTheNewOneWorks() throws Exception {
		AppUser alice = givenUser("alice001");
		String oldToken = bearer(alice);

		// step: change the password
		String newToken = "Bearer " + tokenFrom(mvc.perform(put(USERS + "/username/alice001/update-credentials")
		                                                                                                        .header(
		                                                                                                              HttpHeaders.AUTHORIZATION,
		                                                                                                              oldToken)
		                                                                                                        .contentType(
		                                                                                                              MediaType.APPLICATION_JSON)
		                                                                                                        .content(
		                                                                                                              """
		                                                                                                                    {"oldPassword": "password123", "newPassword": "changed123"}
		                                                                                                                    """))
		                                           .andExpect(status().isOk())
		                                           .andExpect(jsonPath("$.username").value("alice001")));

		// step: the old token is dead, the new one works
		mvc.perform(get(USERS + "/me").header(HttpHeaders.AUTHORIZATION, oldToken))
		   .andExpect(status().isUnauthorized())
		   .andExpect(jsonPath("$.message").value("Authentication is required to access this resource."));
		mvc.perform(get(USERS + "/me").header(HttpHeaders.AUTHORIZATION, newToken))
		   .andExpect(status().isOk())
		   .andExpect(jsonPath("$.username").value("alice001"));

		// step: only the new password logs in
		String ip = nextIp();
		login(ip, "alice001", PASSWORD).andExpect(status().isUnauthorized());
		login(ip, "alice001", "changed123").andExpect(status().isOk());

		assertThat(jdbc.queryForObject("SELECT token_version FROM app_users WHERE username = 'alice001'", Integer.class))
		                                                                                                                 .isEqualTo(
		                                                                                                                       1);
	}

	/**
	 * A rename alone does not bump the token version, but the old token still dies: its subject is
	 * the old username, which no longer loads an account. The new token names the new username.
	 * Catches a response token generated before the rename is applied (it would carry the old name
	 * and fail at once), and a filter that trusted the token's subject without loading the account.
	 *
	 * <p>
	 * <b>Designed status.</b> 401 with "Your account no longer exists...": {@code JwtFilter} maps the
	 * {@code UsernameNotFoundException} from {@code loadUserByUsername("alice001")} to that message.
	 * After a rename the wording is not quite right (the account exists under a new name), but the
	 * frontend only acts on the 401 and logs out, and the user already holds the new token.
	 */
	@Test
	void rename_revokesOldToken_andTheNewTokenCarriesTheNewName() throws Exception {
		AppUser alice = givenUser("alice001");
		String oldToken = bearer(alice);

		// step: rename
		String newToken = "Bearer " + tokenFrom(mvc.perform(put(USERS + "/username/alice001/update-credentials")
		                                                                                                        .header(
		                                                                                                              HttpHeaders.AUTHORIZATION,
		                                                                                                              oldToken)
		                                                                                                        .contentType(
		                                                                                                              MediaType.APPLICATION_JSON)
		                                                                                                        .content(
		                                                                                                              """
		                                                                                                                    {"oldPassword": "password123", "username": "alicerenamed"}
		                                                                                                                    """))
		                                           .andExpect(status().isOk())
		                                           .andExpect(jsonPath("$.username").value("alicerenamed")));

		// step: old token rejected, new one is the renamed account
		mvc.perform(get(USERS + "/me").header(HttpHeaders.AUTHORIZATION, oldToken))
		   .andExpect(status().isUnauthorized())
		   .andExpect(jsonPath("$.message").value("Your account no longer exists. Please log in again."));
		mvc.perform(get(USERS + "/me").header(HttpHeaders.AUTHORIZATION, newToken))
		   .andExpect(status().isOk())
		   .andExpect(jsonPath("$.username").value("alicerenamed"))
		   .andExpect(jsonPath("$.id").value(alice.getId()));
	}

	/**
	 * After alice renames, someone else takes her old name. Her old token names that username and
	 * still has a valid signature and version 0, which the new account also has. It must not log
	 * the holder in as the new account. Catches a {@code validateToken} that drops the user-id
	 * check, an account takeover that only shows with two real rows sharing a username over time.
	 *
	 * <p>
	 * <b>Why the whole stack.</b> {@code JwtServiceTest} checks the uid comparison on hand-built
	 * principals; here the filter loads the real newcomer by the old name and must refuse it.
	 * Designed status: the filter finds an account but {@code validateToken} fails, so the
	 * entry point answers 401 "Authentication is required...".
	 */
	@Test
	void rename_oldTokenDoesNotAuthenticateWhoeverTakesTheOldName() throws Exception {
		AppUser alice = givenUser("alice001");
		String oldToken = bearer(alice);

		// step: alice renames, mallory takes "alice001"
		mvc.perform(put(USERS + "/username/alice001/update-credentials").header(HttpHeaders.AUTHORIZATION, oldToken)
		                                                                .contentType(MediaType.APPLICATION_JSON)
		                                                                .content(
		                                                                      """
		                                                                            {"oldPassword": "password123", "username": "alicerenamed"}
		                                                                            """))
		   .andExpect(status().isOk());
		givenUser("alice001", "mallory@test.local");

		// step: the old token is not mallory's
		mvc.perform(get(USERS + "/me").header(HttpHeaders.AUTHORIZATION, oldToken))
		   .andExpect(status().isUnauthorized())
		   .andExpect(jsonPath("$.message").value("Authentication is required to access this resource."));
	}

	/**
	 * Deleting an account kills its token and its login. Catches a delete that doesn't commit (the
	 * token would keep working) and a filter that let a token for a missing account through.
	 * The row count follows because a 401 alone can't tell "deleted" from "token broken".
	 *
	 * <p>
	 * Designed statuses: 204 from {@code AppUserController.deleteUser}; 401 "Your account no longer
	 * exists..." from {@code JwtFilter}'s {@code UsernameNotFoundException} branch; and the login
	 * 401 "The credentials provided are not valid." from {@code AppUserService.login}, the same
	 * answer as a wrong password, so it does not reveal that the name was ever registered.
	 */
	@Test
	void accountDeletion_revokesItsToken_andLoginFails() throws Exception {
		AppUser alice = givenUser("alice001");
		String token = bearer(alice);

		// step: delete
		mvc.perform(delete(USERS + "/username/alice001").header(HttpHeaders.AUTHORIZATION, token)
		                                                .contentType(MediaType.APPLICATION_JSON)
		                                                .content("""
		                                                      {"password": "password123"}
		                                                      """))
		   .andExpect(status().isNoContent());

		// step: token and login both refused
		mvc.perform(get(USERS + "/me").header(HttpHeaders.AUTHORIZATION, token))
		   .andExpect(status().isUnauthorized())
		   .andExpect(jsonPath("$.message").value("Your account no longer exists. Please log in again."));
		login(nextIp(), "alice001", PASSWORD).andExpect(status().isUnauthorized())
		                                     .andExpect(jsonPath("$.message").value(
		                                           "The credentials provided are not valid."));

		assertThat(jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class)).isZero();
	}

	/**
	 * Five wrong passwords for one username from one address lock that pair: the sixth attempt is
	 * 429 even with the right password, while the same account still logs in from another address.
	 * Catches a controller that stops calling {@code loginFailed} (no lockout at all) or checks the
	 * bucket only after authenticating (the right password would slip through and confirm a guess).
	 *
	 * <p>
	 * <b>Why the whole stack.</b> {@code AuthThrottleTest} proves the buckets with a fake clock and
	 * the controller test proves the calls with a mocked throttle; this is the real singleton
	 * behind real authentication. Each address comes from {@link #nextIp()} so the throttle state
	 * left by other tests (the bucket lives as long as the cached context) can't change the count.
	 */
	@Test
	void fiveFailedLogins_lockThatUserOnThatIp_evenWithTheRightPassword() throws Exception {
		givenUser("alice001");
		String ip = nextIp();

		// step: five failures
		for (int i = 0; i < 5; i++) {
			login(ip, "alice001", "wrongpass1").andExpect(status().isUnauthorized());
		}

		// step: the right password is now throttled on this address
		login(ip, "alice001", PASSWORD).andExpect(status().isTooManyRequests())
		                               .andExpect(header().exists(HttpHeaders.RETRY_AFTER));

		// step: but not from another address
		login(nextIp(), "alice001", PASSWORD).andExpect(status().isOk());
	}

	/**
	 * The eleventh sign-up from one address within 15 minutes is refused with 429 and a
	 * {@code Retry-After}, and creates no account. Catches a sign-up endpoint that stops calling
	 * {@code beforeSignUp}, or calls it after saving (the eleventh account would exist despite the
	 * 429). The count follows because the 429 alone can't show whether the row was written first.
	 *
	 * <p>
	 * Its own address so the ten allowed sign-ups are exactly these ten. That is also why every
	 * other test that signs up over HTTP uses {@link #nextIp()}.
	 */
	@Test
	void eleventhSignUpFromOneIp_isThrottledWithRetryAfter() throws Exception {
		String ip = nextIp();

		// step: ten allowed
		for (int i = 0; i < 10; i++) {
			signUp(ip, "signup0" + i).andExpect(status().isCreated());
		}

		// step: the eleventh is refused
		signUp(ip, "signup10").andExpect(status().isTooManyRequests())
		                      .andExpect(header().exists(HttpHeaders.RETRY_AFTER));

		assertThat(jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class)).isEqualTo(10);
	}

	private ResultActions login(String ip, String username, String password) throws Exception {
		return mvc.perform(post(USERS + "/login").with(fromIp(ip))
		                                         .contentType(MediaType.APPLICATION_JSON)
		                                         .content("""
		                                               {"username": "%s", "password": "%s"}
		                                               """.formatted(username, password)));
	}

	private ResultActions signUp(String ip, String username) throws Exception {
		return mvc.perform(post(USERS + "/sign-up").with(fromIp(ip))
		                                           .contentType(MediaType.APPLICATION_JSON)
		                                           .content(
		                                                 """
		                                                       {"email": "%s@test.local", "username": "%s", "password": "secret123"}
		                                                       """
		                                                          .formatted(username, username)));
	}

	private static String tokenFrom(ResultActions result) throws Exception {
		return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.token");
	}
}
