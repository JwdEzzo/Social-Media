package com.instragram.project.support;

import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The one Postgres container for the whole test JVM, shared by both test bases. Static and left to
 * Ryuk: a JUnit {@code @Container} or {@code @ImportTestcontainers} would stop it under a cached
 * context. Flyway migrates it once, when the first context starts (see {@code schema-test.properties}).
 */
public final class SharedPostgres {

	public static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

	static {
		POSTGRES.start();
	}

	private SharedPostgres() {
	}
}
