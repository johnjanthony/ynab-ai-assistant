package com.johnanthony.ynab.payments;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

/**
 * Turns on scheduling for the card payment scheduler, only when it is enabled and only in the http
 * profile (the Windows Service), so no other instance of the server ever writes payments. The stdio
 * profile also forces it off in its properties.
 */
@Configuration
@Profile("http")
@EnableScheduling
@ConditionalOnProperty(name = "ynab.card-payments.enabled", havingValue = "true")
public class CardPaymentsConfig {

	@Bean
	public Clock clock() {
		return Clock.systemDefaultZone();
	}
}
