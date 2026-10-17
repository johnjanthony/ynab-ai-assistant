package com.johnanthony.ynab.payments;

import com.johnanthony.ynab.client.YnabClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
		"ynab.card-payments.enabled=true",
		"ynab.personal-token=test-token",
		"spring.ai.google.genai.api-key=test-key"
})
@ActiveProfiles("http")
class CardPaymentsEnabledContextTest {

	@MockitoBean
	private YnabClient client;

	@MockitoBean
	private AlertMailer mailer;

	@Autowired
	private ApplicationContext applicationContext;

	@Autowired
	private ToolCallbackProvider toolCallbackProvider;

	@Test
	@DisplayName("enabling the scheduler wires it into the context and adds no MCP tool")
	void schedulerIsWiredWhenEnabled() {
		assertThat(applicationContext.getBeanNamesForType(CardPaymentScheduler.class)).hasSize(1);
		assertThat(toolCallbackProvider.getToolCallbacks()).hasSize(11);
	}
}
