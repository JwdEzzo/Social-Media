package com.instragram.project.configuration;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The fields a client may sort this {@code Pageable} by, e.g.
 * {@code @SortableBy({"id", "username"})}. <br>
 * Without it, only the fields in the parameter's
 * {@code @PageableDefault(sort = ...)} are allowed. Enforced by
 * {@link SortWhitelistInterceptor}.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface SortableBy {
	String[] value();
}
