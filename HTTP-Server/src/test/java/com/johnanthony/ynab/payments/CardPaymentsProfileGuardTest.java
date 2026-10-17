package com.johnanthony.ynab.payments;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultBootstrapContext;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Loads the real application properties the way Spring Boot does, without starting the app: the stdio
 * profile starts an MCP server on stdin/stdout, which a test JVM cannot host.
 */
class CardPaymentsProfileGuardTest {

	private static StandardEnvironment environmentWithEnabledVariable(String... profiles) {
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources().addFirst(new MapPropertySource("test-env", Map.of("CARD_PAYMENTS_ENABLED", "true")));
		ConfigDataEnvironmentPostProcessor.applyTo(environment, new DefaultResourceLoader(), new DefaultBootstrapContext(), profiles);
		return environment;
	}

	@Test
	@DisplayName("CARD_PAYMENTS_ENABLED=true turns the scheduler on in the http profile")
	void enabledVariableTurnsSchedulerOnForHttp() {
		assertThat(environmentWithEnabledVariable("http").getProperty("ynab.card-payments.enabled")).isEqualTo("true");
	}

	@Test
	@DisplayName("the stdio profile keeps the scheduler off even when CARD_PAYMENTS_ENABLED=true: a second instance must never write payments")
	void stdioProfileKeepsSchedulerOff() {
		assertThat(environmentWithEnabledVariable("stdio").getProperty("ynab.card-payments.enabled")).isEqualTo("false");
	}
}
