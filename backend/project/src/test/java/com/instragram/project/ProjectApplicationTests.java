package com.instragram.project;

import com.instragram.project.integration.IntegrationTestBase;
import org.junit.jupiter.api.Test;

/**
 * Starts the whole application against the shared test container, the same context the flow tests
 * use. Before it extended {@link IntegrationTestBase} this was the one test that needed the local
 * dev Postgres; now the suite needs only Docker.
 */
class ProjectApplicationTests extends IntegrationTestBase {

	@Test
	void contextLoads() {
	}

}
