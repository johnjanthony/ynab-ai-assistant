package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import com.johnanthony.ynab.client.YnabModels.Account;
import com.johnanthony.ynab.client.YnabModels.Budget;
import com.johnanthony.ynab.client.YnabModels.Category;
import com.johnanthony.ynab.client.YnabModels.CategoryGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Discovery tools — the {@code listBudgets} / {@code listAccounts} /
 * {@code listCategories} triplet that callers use to orient themselves
 * before asking targeted questions. Each returns a {@code LinkedHashMap}
 * projection suitable for direct serialization to an MCP / AI client.
 */
@Component
public class BudgetTools implements YnabToolBean {

	private final ToolUtils utils;
	private final YnabClient client;

	private static final Set<String> SYSTEM_CATEGORY_GROUPS = Set.of(
			"Credit Card Payments", "Internal Master Category", "Hidden Categories"
	);

	public BudgetTools(ToolUtils utils) {
		this.utils = utils;
		this.client = utils.getClient();
	}

	@Tool(description = "Return all budgets the server can see. Call once per session when you don't know the budget_id.")
	public Object listBudgets() {
		try {
			List<Map<String, Object>> result = new ArrayList<>();
			for (Budget b : client.getBudgets()) {
				Map<String, Object> map = new LinkedHashMap<>();
				map.put("id", b.id());
				map.put("name", b.name());
				map.put("last_modified_on", b.lastModifiedOn());
				map.put("currency_iso_code", b.currencyFormat() != null ? b.currencyFormat().isoCode() : null);
				result.add(map);
			}
			return result;
		} catch (YnabError e) {
			return utils.errorFrom(e);
		}
	}

	@Tool(description = "List accounts in a budget. Pass budget_id to target a specific budget; omit to use the default. Set include_closed=true to include closed accounts. Returns id, name, type, on_budget, closed, and formatted balances.")
	public Object listAccounts(
			@ToolParam(description = "UUID or 'last-used'. Defaults to the server's YNAB_DEFAULT_BUDGET_ID.", required = false) String budgetId,
			@ToolParam(description = "when True, include closed accounts. Default False.", required = false) Boolean includeClosed) {
		String bid = utils.resolveBudgetId(budgetId);
		if (bid == null) return utils.missingBudget();
		if (includeClosed == null) includeClosed = false;

		try {
			List<Map<String, Object>> out = new ArrayList<>();
			for (Account a : client.getAccounts(bid)) {
				if (Boolean.TRUE.equals(a.deleted())) continue;
				if (Boolean.TRUE.equals(a.closed()) && !includeClosed) continue;
				Map<String, Object> map = new LinkedHashMap<>();
				map.put("id", a.id());
				map.put("name", a.name());
				map.put("type", a.type());
				map.put("on_budget", a.onBudget() != null ? a.onBudget() : true);
				map.put("closed", a.closed() != null ? a.closed() : false);
				map.put("balance", utils.formatCurrency(a.balance()));
				map.put("cleared_balance", utils.formatCurrency(a.clearedBalance()));
				map.put("uncleared_balance", utils.formatCurrency(a.unclearedBalance()));
				out.add(map);
			}
			return out;
		} catch (YnabError e) {
			return utils.errorFrom(e);
		}
	}

	@Tool(description = "List category groups and categories for the current month. Pass budget_id to target a specific budget; omit to use the default. Each category has an overdrawn bool flag.")
	public Object listCategories(
			@ToolParam(description = "UUID or 'last-used'. Defaults to YNAB_DEFAULT_BUDGET_ID.", required = false) String budgetId) {
		String bid = utils.resolveBudgetId(budgetId);
		if (bid == null) return utils.missingBudget();

		try {
			List<Map<String, Object>> groupsOut = new ArrayList<>();
			for (CategoryGroup group : client.getCategories(bid)) {
				if (Boolean.TRUE.equals(group.deleted()) || Boolean.TRUE.equals(group.hidden())) continue;
				if (SYSTEM_CATEGORY_GROUPS.contains(group.name())) continue;

				List<Map<String, Object>> catsOut = new ArrayList<>();
				if (group.categories() != null) {
					for (Category cat : group.categories()) {
						if (Boolean.TRUE.equals(cat.deleted()) || Boolean.TRUE.equals(cat.hidden())) continue;
						long balanceMu = cat.balance() != null ? cat.balance() : 0L;

						Map<String, Object> map = new LinkedHashMap<>();
						map.put("id", cat.id());
						map.put("name", cat.name());
						map.put("budgeted", utils.formatCurrency(cat.budgeted()));
						map.put("activity", utils.formatCurrency(cat.activity()));
						map.put("balance", utils.formatCurrency(balanceMu));
						map.put("balance_milliunits", balanceMu);
						map.put("overdrawn", balanceMu < 0);
						catsOut.add(map);
					}
				}
				if (!catsOut.isEmpty()) {
					groupsOut.add(Map.of("group_name", group.name(), "categories", catsOut));
				}
			}
			return Map.of("groups", groupsOut);
		} catch (YnabError e) {
			return utils.errorFrom(e);
		}
	}
}
