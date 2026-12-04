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
 * The account and token lifecycle against real rows: sign-up, login, credential changes,
 * deletion and the login throttle. The unit tests mock the repository, so only here does the
 * next request's filter load the row a credential change just wrote.
 */
class AuthFlowTest extends IntegrationTestBase {

	private static final String USERS = "/api/instagram/users";

	/**
	 * A new account can sign up, log in and use its token. Catches a password stored unencoded
	 * (login compares BCrypt hashes) or a login token the filter rejects.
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
		      .andExpect(jsonPath("$.username").value("newuser01")));

		// step: the token works
		mvc.perform(get(USERS + "/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
		      .andExpect(status().isOk())
		      .andExpect(jsonPath("$.username").value("newuser01"))
		      .andExpect(jsonPath("$.email").value("newuser1@test.local"));

		String stored = jdbc.queryForObject("SELECT password FROM app_users WHERE username = 'newuser01'", String.class);
		assertThat(stored).isNotEqualTo("secret123").startsWith("$2");
	}

	/**
	 * A password change kills every other session: the old token gets 401, the returned one works
	 * and only the new password logs in. Catches a missing or unsaved {@code tokenVersion + 1}.
	 */
	@Test
	void passwordChange_revokesOldToken_andTheNewOneWorks() throws Exception {
		AppUser alice = givenUser("alice001");
		String oldToken = bearer(alice);

		// step: change the password
		String newToken = "Bearer " + tokenFrom(mvc.perform(put(USERS + "/username/alice001/update-credentials")
		      .header(HttpHeaders.AUTHORIZATION, oldToken)
		      .contentType(MediaType.APPLICATION_JSON)
		      .content("""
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
		      .isEqualTo(1);
	}

	/**
	 * A rename kills the old token without a version bump: its subject no longer loads an account.
	 * Catches a response token built before the rename, and a filter that trusts the subject. The
	 * 401's "no longer exists" is slightly off here, but the frontend only acts on the status.
	 */
	@Test
	void rename_revokesOldToken_andTheNewTokenCarriesTheNewName() throws Exception {
		AppUser alice = givenUser("alice001");
		String oldToken = bearer(alice);

		// step: rename
		String newToken = "Bearer " + tokenFrom(mvc.perform(put(USERS + "/username/alice001/update-credentials")
		      .header(HttpHeaders.AUTHORIZATION, oldToken)
		      .contentType(MediaType.APPLICATION_JSON)
		      .content("""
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
	 * After alice renames, mallory takes her old name. alice's old token (same name, valid
	 * signature, version 0 like mallory's) must not log in as mallory. Catches a
	 * {@code validateToken} without the user-id check: an account takeover.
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
	 * Deleting an account kills its token and its login. Catches a delete that doesn't commit. The
	 * login 401 matches a wrong password's, so it doesn't reveal the name was ever registered.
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
		      .andExpect(jsonPath("$.message").value("The credentials provided are not valid."));

		assertThat(jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class)).isZero();
	}

	/**
	 * Five wrong passwords for one username from one address lock that pair: the sixth is 429 even
	 * with the right password, while another address still logs in. Catches checking the bucket only
	 * after authenticating, which would confirm a guess.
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
	 * The eleventh sign-up from one address in 15 minutes is a 429 and creates no account. Its own
	 * address, so the ten allowed are exactly these; other sign-up tests use {@link #nextIp()}.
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
		      .content("""
		            {"email": "%s@test.local", "username": "%s", "password": "secret123"}
		            """.formatted(username, username)));
	}

	private static String tokenFrom(ResultActions result) throws Exception {
		return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.token");
	}
}
