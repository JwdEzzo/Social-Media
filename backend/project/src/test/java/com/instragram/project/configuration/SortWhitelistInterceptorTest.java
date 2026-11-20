package com.instragram.project.configuration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.instragram.project.exception.BadRequestException;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.method.HandlerMethod;

/**
 * B18: a client sort may only name fields the endpoint allows, so no list can
 * be ordered by email, password or a nested path such as appUser.email.
 */
class SortWhitelistInterceptorTest {

	private static final Set<String> USER_FIELDS = Set.of("id", "username");

	@Test
	void acceptsAllowedFieldsWithOrWithoutDirection() {
		assertDoesNotThrow(() -> SortWhitelistInterceptor.requireAllowed(
				new String[] { "username,asc", "id", "id,DESC", "username,desc,ignorecase" }, USER_FIELDS));
	}

	@Test
	void acceptsSeveralFieldsInOneParameter() {
		assertDoesNotThrow(() -> SortWhitelistInterceptor.requireAllowed(new String[] { "username,id,asc" }, USER_FIELDS));
	}

	@Test
	void rejectsHiddenFields() {
		for (String sort : new String[] { "password", "email,asc", "id,password,desc" }) {
			assertThrows(BadRequestException.class,
					() -> SortWhitelistInterceptor.requireAllowed(new String[] { sort }, USER_FIELDS), sort);
		}
	}

	@Test
	void rejectsNestedPaths() {
		assertThrows(BadRequestException.class,
				() -> SortWhitelistInterceptor.requireAllowed(new String[] { "appUser.email" }, Set.of("createdAt")));
	}

	@Test
	void rejectsAnyFieldWhenNothingIsAllowed() {
		assertThrows(BadRequestException.class,
				() -> SortWhitelistInterceptor.requireAllowed(new String[] { "id" }, Set.of()));
	}

	@Test
	void ignoresEmptySortParameters() {
		assertDoesNotThrow(() -> SortWhitelistInterceptor.requireAllowed(new String[] { "", " , " }, Set.of()));
	}

	// Handlers shaped like the real controllers
	static class Handlers {
		public void explicit(@SortableBy({ "id", "username" }) @PageableDefault(sort = "id") Pageable pageable) {
		}

		public void fromDefault(@PageableDefault(sort = "createdAt") Pageable pageable) {
		}

		public void noDefaultSort(@PageableDefault(size = 20) Pageable pageable) {
		}

		public void notPaged(String q) {
		}
	}

	private static Set<String> allowedFor(String methodName, Class<?>... types) throws NoSuchMethodException {
		HandlerMethod method = new HandlerMethod(new Handlers(), Handlers.class.getMethod(methodName, types));
		return SortWhitelistInterceptor.allowedSortFields(method);
	}

	@Test
	void sortableByWinsOverPageableDefault() throws Exception {
		assertEquals(USER_FIELDS, allowedFor("explicit", Pageable.class));
	}

	@Test
	void fallsBackToPageableDefaultSort() throws Exception {
		assertEquals(Set.of("createdAt"), allowedFor("fromDefault", Pageable.class));
	}

	@Test
	void allowsNothingWhenThereIsNoDefaultSort() throws Exception {
		assertEquals(Set.of(), allowedFor("noDefaultSort", Pageable.class));
	}

	@Test
	void skipsHandlersWithoutAPageable() throws Exception {
		assertNull(allowedFor("notPaged", String.class));
	}
}
