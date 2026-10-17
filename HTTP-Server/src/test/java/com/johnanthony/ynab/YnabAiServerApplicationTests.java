package com.johnanthony.ynab;

import com.johnanthony.ynab.payments.CardPaymentScheduler;
import com.johnanthony.ynab.tools.YnabToolBean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
				"ynab.personal-token=test-token",
				"spring.ai.google.genai.api-key=test-key"
		}
)
class YnabAiServerApplicationTests {

	@Autowired
	private List<YnabToolBean> toolBeans;

	@Autowired
	private ToolCallbackProvider toolCallbackProvider;

	@Autowired
	private ApplicationContext applicationContext;

	@Autowired
	private ClientHttpRequestFactorySettings httpClientSettings;

	@Test
	@DisplayName("the card payment scheduler is absent unless explicitly enabled - a test or second instance must never write payments")
	void cardPaymentSchedulerIsAbsentUnlessEnabled() {
		assertThat(applicationContext.getBeanNamesForType(CardPaymentScheduler.class)).isEmpty();
	}

	@Test
	@DisplayName("outbound YNAB and AgentMail calls time out, so a hung connection cannot stall the unattended card payment run forever")
	void outboundHttpCallsHaveTimeouts() {
		assertThat(httpClientSettings.connectTimeout()).isEqualTo(Duration.ofSeconds(10));
		assertThat(httpClientSettings.readTimeout()).isEqualTo(Duration.ofSeconds(30));
	}

	@Test
	@DisplayName("Spring context loads: all 5 tool beans discovered via the YnabToolBean marker")
	void contextLoadsAndDiscoversToolBeans() {
		assertThat(toolBeans).hasSize(5);
		assertThat(toolBeans).extracting(b -> b.getClass().getSimpleName())
				.containsExactlyInAnyOrder("BudgetTools", "CacheTools", "ExportTools", "ForecastTools", "ForensicsTools");
	}

	@Test
	@DisplayName("ToolCallbackProvider registers exactly 11 @Tool methods — guards against accidental removal or rename missing Spring AI's reflection")
	void toolCallbackProviderRegistersExpectedCount() {
		assertThat(toolCallbackProvider).isNotNull();
		assertThat(toolCallbackProvider.getToolCallbacks())
				.as("count drift here means a @Tool method was added, removed, or renamed and the README's '11 Financial Tools' claim is stale")
				.hasSize(11);
	}

	@Test
	@DisplayName("Registered tool names match the README's documented surface exactly — catches rename drift that would silently break CLIs")
	void toolCallbackProviderExposesDocumentedNames() {
		assertThat(toolCallbackProvider.getToolCallbacks())
				.extracting(cb -> cb.getToolDefinition().name())
				.containsExactlyInAnyOrder(
						"listBudgets",
						"listAccounts",
						"listCategories",
						"findLastTransactions",
						"searchTransactions",
						"spendingSummary",
						"getMonthBudget",
						"listScheduledTransactions",
						"projectAccountBalance",
						"exportTransactions",
						"refreshBudgetCache");
	}
}
