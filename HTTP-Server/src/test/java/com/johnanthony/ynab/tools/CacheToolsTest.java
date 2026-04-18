package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CacheToolsTest {

	private static final String DEFAULT_BUDGET = "default-budget";

	private YnabClient client;
	private CacheTools tools;
	private CacheTools toolsNoDefault;

	@BeforeEach
	void setUp() {
		client = mock(YnabClient.class);
		tools = new CacheTools(new ToolUtils(client, DEFAULT_BUDGET));
		toolsNoDefault = new CacheTools(new ToolUtils(client, ""));
	}

	@Test
	@DisplayName("refreshBudgetCache: clears cache for default budget and returns the cleared-families list")
	void refreshBudgetCacheReturnsClearedFamilies() {
		when(client.clearBudgetCache(DEFAULT_BUDGET)).thenReturn(List.of("accounts", "transactions"));

		Map<String, Object> result = (Map<String, Object>) tools.refreshBudgetCache(null);

		assertThat(result).containsEntry("budget_id", DEFAULT_BUDGET);
		assertThat(result).containsEntry("cleared", List.of("accounts", "transactions"));
		verify(client).clearBudgetCache(DEFAULT_BUDGET);
	}

	@Test
	@DisplayName("refreshBudgetCache: no budget_id and no default returns BadInput rather than crashing")
	void refreshBudgetCacheMissingBudgetReturnsBadInput() {
		Map<String, Object> result = (Map<String, Object>) toolsNoDefault.refreshBudgetCache(null);
		Map<String, Object> err = (Map<String, Object>) result.get("error");
		assertThat(err).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("refreshBudgetCache: explicit budget_id overrides the default — targeted invalidation")
	void refreshBudgetCacheExplicitBudgetId() {
		when(client.clearBudgetCache("other-budget")).thenReturn(List.of("accounts"));

		Map<String, Object> result = (Map<String, Object>) tools.refreshBudgetCache("other-budget");

		assertThat(result).containsEntry("budget_id", "other-budget");
		verify(client).clearBudgetCache("other-budget");
	}
}
