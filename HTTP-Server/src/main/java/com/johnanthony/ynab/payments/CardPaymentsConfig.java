package com.johnanthony.ynab.payments;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

/**
 * Turns on scheduling for the card payment scheduler, and only when it is enabled. The stdio profile
 * forces it off, so only the Windows Service instance ever writes payments.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ynab.card-payments.enabled", havingValue = "true")
public class CardPaymentsConfig {

	@Bean
	public Clock clock() {
		return Clock.systemDefaultZone();
	}
}
