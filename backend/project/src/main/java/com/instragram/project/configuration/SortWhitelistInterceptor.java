package com.instragram.project.configuration;

import com.instragram.project.exception.BadRequestException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Rejects a client {@code ?sort=} that names a field the endpoint does not
 * allow, with a {@code 400}. <br>
 * Spring Data turns {@code ?sort=x} into {@code ORDER BY alias.x} for any
 * property path: {@code password}, {@code email}, or a nested one like
 * {@code appUser.email}. Paging through a list sorted by a hidden field leaks
 * it one comparison at a time, and an unknown field fails as a 500. <br>
 * The allowed fields come from {@link SortableBy} on the {@code Pageable}
 * parameter, or else from its {@code @PageableDefault(sort = ...)}, so a new
 * endpoint is limited to its own default sort without any extra code.
 */
@Component
public class SortWhitelistInterceptor implements HandlerInterceptor {

	private static final String SORT_PARAM = "sort";
	// Spring Data reads these as the direction and case flag, not as properties
	private static final Set<String> SORT_KEYWORDS = Set.of("asc", "desc", "ignorecase");

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		String[] sorts = request.getParameterValues(SORT_PARAM);
		if (sorts == null || !(handler instanceof HandlerMethod method)) {
			return true;
		}
		Set<String> allowed = allowedSortFields(method);
		if (allowed != null) {
			requireAllowed(sorts, allowed);
		}
		return true;
	}

	/**
	 * The fields the handler's {@code Pageable} may be sorted by, or {@code null}
	 * when the handler takes no {@code Pageable}.
	 */
	static Set<String> allowedSortFields(HandlerMethod method) {
		for (MethodParameter parameter : method.getMethodParameters()) {
			if (!Pageable.class.isAssignableFrom(parameter.getParameterType())) {
				continue;
			}
			SortableBy sortableBy = parameter.getParameterAnnotation(SortableBy.class);
			if (sortableBy != null) {
				return Set.of(sortableBy.value());
			}
			PageableDefault pageableDefault = parameter.getParameterAnnotation(PageableDefault.class);
			return pageableDefault == null ? Set.of() : Set.of(pageableDefault.sort());
		}
		return null;
	}

	/**
	 * Each value is Spring's {@code property[,property...][,asc|desc][,ignorecase]}.
	 * Throws on the first property that is not allowed.
	 */
	static void requireAllowed(String[] sorts, Set<String> allowed) {
		for (String sort : sorts) {
			for (String token : sort.split(",")) {
				String property = token.trim();
				if (property.isEmpty() || SORT_KEYWORDS.contains(property.toLowerCase(Locale.ROOT))) {
					continue;
				}
				if (!allowed.contains(property)) {
					throw new BadRequestException(allowed.isEmpty()
					      ? "This list cannot be sorted."
					      : "This list can only be sorted by: " + String.join(", ", new TreeSet<>(allowed)) + ".");
				}
			}
		}
	}
}
