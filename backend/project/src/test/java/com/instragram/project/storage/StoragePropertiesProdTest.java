package com.instragram.project.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.ResourcePropertySource;

/**
 * application-prod.properties has no fallbacks for {@code app.storage.*}: a prod
 * run missing any STORAGE_* variable must refuse to start. Spring leaves an
 * unresolvable {@code ${X}} as that literal text, which is not blank, so only
 * {@code ${X:}} (empty when unset) makes {@code @NotBlank} reject it.
 */
class StoragePropertiesProdTest {

	private static final Map<String, Object> ALL_SET = Map.of("STORAGE_ENDPOINT", "https://r2.example",
	      "STORAGE_PUBLIC_ENDPOINT", "https://r2.example", "STORAGE_BUCKET", "instagram", "STORAGE_ACCESS_KEY",
	      "ak", "STORAGE_SECRET_KEY", "sk");

	@Configuration
	@EnableConfigurationProperties(StorageProperties.class)
	static class BindOnly {
	}

	@ParameterizedTest
	@ValueSource(strings = {"STORAGE_ENDPOINT", "STORAGE_PUBLIC_ENDPOINT", "STORAGE_BUCKET", "STORAGE_ACCESS_KEY",
	      "STORAGE_SECRET_KEY"})
	void prodStartupFails_whenAStorageVariableIsUnset(String unset) {
		// Arrange
		Map<String, Object> env = new HashMap<>(ALL_SET);
		env.remove(unset);

		// Act + Assert
		runnerWithProdPropertiesAnd(env).run(context -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure()).rootCause().isInstanceOf(BindValidationException.class);
		});
	}

	@ParameterizedTest
	@ValueSource(strings = "all set")
	void prodStartupSucceeds_whenEveryStorageVariableIsSet(String ignored) {
		runnerWithProdPropertiesAnd(ALL_SET).run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(StorageProperties.class).bucket()).isEqualTo("instagram");
		});
	}

	/** A null timeout means "no timeout" to the SDK, so the defaults must always bind. */
	@ParameterizedTest
	@ValueSource(strings = "all set")
	void storageTimeoutsHaveDefaults_whenNotConfigured(String ignored) {
		runnerWithProdPropertiesAnd(ALL_SET).run(context -> {
			StorageProperties props = context.getBean(StorageProperties.class);
			assertThat(props.callTimeout()).isEqualTo(Duration.ofSeconds(10));
			assertThat(props.attemptTimeout()).isEqualTo(Duration.ofSeconds(5));
		});
	}

	/**
	 * Only application-prod.properties plus {@code env}: the real OS environment and
	 * system properties are removed so a developer's own STORAGE_* can't hide a miss.
	 */
	private static ApplicationContextRunner runnerWithProdPropertiesAnd(Map<String, Object> env) {
		return new ApplicationContextRunner().withUserConfiguration(BindOnly.class).withInitializer(context -> {
			MutablePropertySources sources = context.getEnvironment().getPropertySources();
			sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
			sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
			sources.addLast(prodProperties());
			sources.addLast(new MapPropertySource("fakeEnv", env));
		});
	}

	private static ResourcePropertySource prodProperties() {
		try {
			return new ResourcePropertySource("prod", "classpath:application-prod.properties");
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
