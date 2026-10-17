package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabModels.Account;
import com.johnanthony.ynab.client.YnabModels.Budget;
import com.johnanthony.ynab.client.YnabModels.Category;
import com.johnanthony.ynab.client.YnabModels.CategoryGroup;
import com.johnanthony.ynab.client.YnabModels.CurrencyFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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

	private static Account account(String id, String name, String type, boolean onBudget, boolean closed, long balance, long cleared, long uncleared) {
		return new Account(id, name, type, onBudget, closed, false, balance, cleared, uncleared, null, null, null, null);
	}

	private static CategoryGroup group(String name, boolean deleted, boolean hidden, List<Category> categories) {
		return new CategoryGroup(null, name, deleted, hidden, categories);
	}

	private static Category category(String id, String name, boolean deleted, boolean hidden, long budgeted, long activity, long balance) {
		return new Category(id, name, null, deleted, hidden, budgeted, activity, balance);
	}

	@Test
	@DisplayName("listBudgets: projects to summary with currency_iso_code pulled from nested currency_format")
	void listBudgetsReturnsSummaries() {
		when(client.getBudgets()).thenReturn(List.of(
				new Budget("b1", "My Budget", "2026-04-15T12:00:00Z", new CurrencyFormat("USD"))));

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
		when(client.getBudgets()).thenReturn(List.of(
				new Budget("b1", "B", "t", null)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listBudgets();
		assertThat(result.get(0)).containsEntry("currency_iso_code", null);
	}

	@Test
	@DisplayName("listAccounts: formats balance/cleared/uncleared as currency strings; preserves type+on_budget+closed")
	void listAccountsDefaultBudget() {
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				account("a1", "Checking", "checking", true, false, 125000L, 120000L, 5000L)));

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
				account("a1", "Open", "checking", true, false, 0L, 0L, 0L),
				account("a2", "Closed", "checking", true, true, 0L, 0L, 0L)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listAccounts(null, null);
		assertThat(result).extracting(a -> a.get("name")).containsExactly("Open");
	}

	@Test
	@DisplayName("listAccounts: include_closed=true surfaces closed accounts alongside open — for historical reporting")
	void listAccountsIncludeClosed() {
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				account("a1", "Open", "checking", true, false, 0L, 0L, 0L),
				account("a2", "Closed", "checking", true, true, 0L, 0L, 0L)));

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
				group("Everyday", false, false, List.of(
						category("c1", "Groceries", false, false, 50000L, -42000L, 8000L),
						category("c2", "Restaurants", false, false, 20000L, -25000L, -5000L))),
				group("Credit Card Payments", false, false, List.of()),
				group("Hidden", false, true, List.of())));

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
