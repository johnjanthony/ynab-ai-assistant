package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
@SuppressWarnings("unchecked")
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
            List<Map<String, Object>> budgets = client.getBudgets();
            List<Map<String, Object>> result = new ArrayList<>();
            for (Map<String, Object> b : budgets) {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("id", b.get("id"));
                map.put("name", b.get("name"));
                map.put("last_modified_on", b.get("last_modified_on"));
                Map<String, Object> currency = (Map<String, Object>) b.get("currency_format");
                map.put("currency_iso_code", currency != null ? currency.get("iso_code") : null);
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
            List<Map<String, Object>> raw = client.getAccounts(bid);
            List<Map<String, Object>> out = new ArrayList<>();
            for (Map<String, Object> a : raw) {
                if (Boolean.TRUE.equals(a.get("deleted"))) continue;
                if (Boolean.TRUE.equals(a.get("closed")) && !includeClosed) continue;
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("id", a.get("id"));
                map.put("name", a.get("name"));
                map.put("type", a.get("type"));
                map.put("on_budget", a.getOrDefault("on_budget", true));
                map.put("closed", a.getOrDefault("closed", false));
                map.put("balance", utils.formatCurrency(a.get("balance")));
                map.put("cleared_balance", utils.formatCurrency(a.get("cleared_balance")));
                map.put("uncleared_balance", utils.formatCurrency(a.get("uncleared_balance")));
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
            List<Map<String, Object>> rawGroups = client.getCategories(bid);
            List<Map<String, Object>> groupsOut = new ArrayList<>();
            for (Map<String, Object> group : rawGroups) {
                if (Boolean.TRUE.equals(group.get("deleted")) || Boolean.TRUE.equals(group.get("hidden"))) continue;
                if (SYSTEM_CATEGORY_GROUPS.contains(group.get("name"))) continue;

                List<Map<String, Object>> catsOut = new ArrayList<>();
                List<Map<String, Object>> cats = (List<Map<String, Object>>) group.get("categories");
                if (cats != null) {
                    for (Map<String, Object> cat : cats) {
                        if (Boolean.TRUE.equals(cat.get("deleted")) || Boolean.TRUE.equals(cat.get("hidden"))) continue;
                        Number balanceNum = (Number) cat.get("balance");
                        long balanceMu = balanceNum != null ? balanceNum.longValue() : 0L;
                        
                        Map<String, Object> map = new LinkedHashMap<>();
                        map.put("id", cat.get("id"));
                        map.put("name", cat.get("name"));
                        map.put("budgeted", utils.formatCurrency(cat.get("budgeted")));
                        map.put("activity", utils.formatCurrency(cat.get("activity")));
                        map.put("balance", utils.formatCurrency(balanceMu));
                        map.put("balance_milliunits", balanceMu);
                        map.put("overdrawn", balanceMu < 0);
                        catsOut.add(map);
                    }
                }
                if (!catsOut.isEmpty()) {
                    groupsOut.add(Map.of("group_name", group.get("name"), "categories", catsOut));
                }
            }
            return Map.of("groups", groupsOut);
        } catch (YnabError e) {
            return utils.errorFrom(e);
        }
    }
}
