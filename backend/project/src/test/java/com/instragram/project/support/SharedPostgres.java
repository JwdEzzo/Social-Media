package com.instragram.project.support;

import org.testcontainers.containers.PostgreSQLContainer;

/**
 * The one Postgres 17 container for the whole test JVM, used by both {@code RepositoryTestBase}
 * and {@code IntegrationTestBase}. They are different Spring contexts, but a static field lives
 * once per JVM, so both point at the same database and Docker starts one container per run.
 *
 * <p>
 * Started in a static block and never stopped by hand (Testcontainers' Ryuk removes it when the
 * JVM exits). A JUnit {@code @Container} field would stop and restart it for every test class, and
 * Spring's cached context would then point at a dead port.
 *
 * <p>
 * <b>Wiring.</b> Each base declares its own {@code @ServiceConnection} field that refers to
 * {@link #POSTGRES}, which points that context's datasource here and overrides the dev DB URL from
 * {@code application.properties} / {@code .env}. Not {@code @ImportTestcontainers(SharedPostgres.class)}:
 * that registers the container as a bean of each context, so the first context to close at JVM
 * exit stops the container under the other one, whose connection pool then waits out its 30 s
 * connection timeout before the JVM can exit.
 *
 * <p>
 * Both contexts build the schema with {@code create-drop}, so whichever starts second drops and
 * recreates it. That is harmless only while both produce the identical schema, which is why their
 * schema properties live in one file, {@code schema-test.properties}, loaded by both bases. If
 * repository tests fail only when run after integration tests, look there first.
 */
public final class SharedPostgres {

	public static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

	static {
		POSTGRES.start();
	}

	private SharedPostgres() {
	}
}
