package com.instragram.project.dto.user.response;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * GetUserResponse is embedded in comments, replies, notifications and
 * follower lists, and is returned for any username. It must never carry the
 * user's posts: those go through the paged, privacy-checked post endpoints.
 */
class GetUserResponseTest {

	@Test
	void serializedUserHasNoPostsField() throws Exception {
		GetUserResponse user = new GetUserResponse();
		user.setId(1L);
		user.setUsername("private_user");

		String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(user);

		assertFalse(json.contains("\"posts\""), "GetUserResponse leaks posts: " + json);
	}
}
