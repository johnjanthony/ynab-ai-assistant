package com.johnanthony.ynab.payments;

import com.johnanthony.ynab.client.YnabClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Enabled, but in no profile: a dev run or a test JVM on a machine where CARD_PAYMENTS_ENABLED=true is set
 * at Machine scope. The mocks keep this test off the network if the guard ever regresses.
 */
@SpringBootTest(properties = {
		"ynab.card-payments.enabled=true",
		"ynab.personal-token=test-token",
		"spring.ai.google.genai.api-key=test-key"
})
class CardPaymentsOutsideHttpProfileContextTest {

	@MockitoBean
	private YnabClient client;

	@MockitoBean
	private AlertMailer mailer;

	@Autowired
	private ApplicationContext applicationContext;

	@Test
	@DisplayName("enabled outside the http profile, the scheduler is still absent: only the Windows Service may write payments")
	void schedulerIsAbsentOutsideHttpProfile() {
		assertThat(applicationContext.getBeanNamesForType(CardPaymentScheduler.class)).isEmpty();
	}
}
