package com.johnanthony.ynab.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ToolUtilsBudgetIdTest {

	private static final String DEFAULT = "default-uuid";

	@Test
	@DisplayName("Explicit budget_id wins over default when non-empty and not the 'last-used' sentinel")
	void explicitBudgetIdWins() {
		ToolUtils utils = new ToolUtils(null, DEFAULT);
		assertThat(utils.resolveBudgetId("specific-uuid")).isEqualTo("specific-uuid");
	}

	@Test
	@DisplayName("'last-used' sentinel falls back to the configured default budget")
	void lastUsedSentinelFallsBackToDefault() {
		ToolUtils utils = new ToolUtils(null, DEFAULT);
		assertThat(utils.resolveBudgetId("last-used")).isEqualTo(DEFAULT);
	}

	@Test
	@DisplayName("null argument falls back to default")
	void nullArgumentFallsBackToDefault() {
		ToolUtils utils = new ToolUtils(null, DEFAULT);
		assertThat(utils.resolveBudgetId(null)).isEqualTo(DEFAULT);
	}

	@Test
	@DisplayName("empty argument falls back to default")
	void emptyArgumentFallsBackToDefault() {
		ToolUtils utils = new ToolUtils(null, DEFAULT);
		assertThat(utils.resolveBudgetId("")).isEqualTo(DEFAULT);
	}

	@Test
	@DisplayName("No default configured + null argument returns null — caller must handle missingBudget")
	void noDefaultReturnsNull() {
		ToolUtils utils = new ToolUtils(null, "");
		assertThat(utils.resolveBudgetId(null)).isNull();
	}

	@Test
	@DisplayName("No default configured + 'last-used' argument returns null — sentinel with no default resolves to nothing")
	void noDefaultWithLastUsedReturnsNull() {
		ToolUtils utils = new ToolUtils(null, "");
		assertThat(utils.resolveBudgetId("last-used")).isNull();
	}

	@Test
	@DisplayName("No default but explicit budget_id still wins — explicit input bypasses default resolution entirely")
	void noDefaultButExplicitWins() {
		ToolUtils utils = new ToolUtils(null, "");
		assertThat(utils.resolveBudgetId("explicit-uuid")).isEqualTo("explicit-uuid");
	}
}
