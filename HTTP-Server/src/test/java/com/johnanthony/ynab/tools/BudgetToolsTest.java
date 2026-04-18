package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BudgetToolsTest {

	private static final String DEFAULT_BUDGET = "default-budget";

	private YnabClient client;
	private BudgetTools tools;
	private BudgetTools toolsNoDefault;

	@BeforeEach
	void setUp() {
		client = mock(YnabClient.class);
		tools = new BudgetTools(new ToolUtils(client, DEFAULT_BUDGET));
		toolsNoDefault = new BudgetTools(new ToolUtils(client, ""));
	}

	private static Map<String, Object> m(Object... kv) {
		Map<String, Object> out = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			out.put((String) kv[i], kv[i + 1]);
		}
		return out;
	}

	@Test
	@DisplayName("listBudgets: projects to summary with currency_iso_code pulled from nested currency_format")
	void listBudgetsReturnsSummaries() {
		when(client.getBudgets()).thenReturn(List.of(m(
				"id", "b1", "name", "My Budget", "last_modified_on", "2026-04-15T12:00:00Z",
				"currency_format", m("iso_code", "USD"))));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listBudgets();
		assertThat(result).hasSize(1);
		assertThat(result.get(0)).containsEntry("id", "b1");
		assertThat(result.get(0)).containsEntry("name", "My Budget");
		assertThat(result.get(0)).containsEntry("last_modified_on", "2026-04-15T12:00:00Z");
		assertThat(result.get(0)).containsEntry("currency_iso_code", "USD");
	}

	@Test
	@DisplayName("listBudgets: null currency_format yields null currency_iso_code without raising")
	void listBudgetsHandlesNullCurrencyFormat() {
		Map<String, Object> b = m("id", "b1", "name", "B", "last_modified_on", "t");
		b.put("currency_format", null);
		when(client.getBudgets()).thenReturn(List.of(b));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listBudgets();
		assertThat(result.get(0)).containsEntry("currency_iso_code", null);
	}

	@Test
	@DisplayName("listAccounts: formats balance/cleared/uncleared as currency strings; preserves type+on_budget+closed")
	void listAccountsDefaultBudget() {
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(m(
				"id", "a1", "name", "Checking", "type", "checking", "on_budget", true,
				"closed", false, "deleted", false,
				"balance", 125000, "cleared_balance", 120000, "uncleared_balance", 5000)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listAccounts(null, null);
		assertThat(result).hasSize(1);
		Map<String, Object> a = result.get(0);
		assertThat(a).containsEntry("id", "a1");
		assertThat(a).containsEntry("name", "Checking");
		assertThat(a).containsEntry("type", "checking");
		assertThat(a).containsEntry("on_budget", true);
		assertThat(a).containsEntry("closed", false);
		assertThat(a).containsEntry("balance", "$125.00");
		assertThat(a).containsEntry("cleared_balance", "$120.00");
		assertThat(a).containsEntry("uncleared_balance", "$5.00");
	}

	@Test
	@DisplayName("listAccounts: closed accounts hidden by default — caller sees only actionable accounts")
	void listAccountsFiltersClosedByDefault() {
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				m("id", "a1", "name", "Open", "type", "checking", "on_budget", true, "closed", false, "deleted", false, "balance", 0, "cleared_balance", 0, "uncleared_balance", 0),
				m("id", "a2", "name", "Closed", "type", "checking", "on_budget", true, "closed", true, "deleted", false, "balance", 0, "cleared_balance", 0, "uncleared_balance", 0)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listAccounts(null, null);
		assertThat(result).extracting(a -> a.get("name")).containsExactly("Open");
	}

	@Test
	@DisplayName("listAccounts: include_closed=true surfaces closed accounts alongside open — for historical reporting")
	void listAccountsIncludeClosed() {
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				m("id", "a1", "name", "Open", "type", "checking", "on_budget", true, "closed", false, "deleted", false, "balance", 0, "cleared_balance", 0, "uncleared_balance", 0),
				m("id", "a2", "name", "Closed", "type", "checking", "on_budget", true, "closed", true, "deleted", false, "balance", 0, "cleared_balance", 0, "uncleared_balance", 0)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listAccounts(null, true);
		assertThat(result).extracting(a -> a.get("name")).containsExactly("Open", "Closed");
	}

	@Test
	@DisplayName("listAccounts: missing budget_id with no default returns structured BadInput pointing at budget_id field")
	void listAccountsMissingBudgetReturnsBadInput() {
		Map<String, Object> result = (Map<String, Object>) toolsNoDefault.listAccounts(null, null);
		Map<String, Object> err = (Map<String, Object>) result.get("error");
		assertThat(err).containsEntry("type", "BadInput");
		assertThat(err).containsEntry("field", "budget_id");
	}

	@Test
	@DisplayName("listCategories: groups by parent; formats budgeted/activity/balance; exposes milliunits; flags overdrawn when balance<0")
	void listCategoriesGroupsAndFlags() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c1", "name", "Groceries", "deleted", false, "hidden", false, "budgeted", 50000, "activity", -42000, "balance", 8000),
						m("id", "c2", "name", "Restaurants", "deleted", false, "hidden", false, "budgeted", 20000, "activity", -25000, "balance", -5000))),
				m("name", "Credit Card Payments", "deleted", false, "hidden", false, "categories", List.of()),
				m("name", "Hidden", "deleted", false, "hidden", true, "categories", List.of())));

		Map<String, Object> result = (Map<String, Object>) tools.listCategories(null);
		List<Map<String, Object>> groups = (List<Map<String, Object>>) result.get("groups");

		assertThat(groups).hasSize(1);
		assertThat(groups.get(0)).containsEntry("group_name", "Everyday");

		List<Map<String, Object>> cats = (List<Map<String, Object>>) groups.get(0).get("categories");
		assertThat(cats.get(0)).containsEntry("id", "c1").containsEntry("name", "Groceries")
				.containsEntry("budgeted", "$50.00").containsEntry("activity", "-$42.00")
				.containsEntry("balance", "$8.00").containsEntry("balance_milliunits", 8000L)
				.containsEntry("overdrawn", false);
		assertThat(cats.get(1)).containsEntry("overdrawn", true);
	}
}
