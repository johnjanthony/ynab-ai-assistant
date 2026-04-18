package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class CacheTools implements YnabToolBean {

    private final ToolUtils utils;
    private final YnabClient client;

    public CacheTools(ToolUtils utils) {
        this.utils = utils;
        this.client = utils.getClient();
    }

    @Tool(description = "Drop all cached data for the given budget. Makes no HTTP calls - the next tool call that needs data will refetch fresh on cache miss. Use this when the user says they just edited the budget in the web app or when a query result looks implausibly stale.")
    public Object refreshBudgetCache(
            @ToolParam(description = "UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.", required = false) String budgetId) {
        String bid = utils.resolveBudgetId(budgetId);
        if (bid == null) return utils.missingBudget();

        List<String> cleared = client.clearBudgetCache(bid);
        return Map.of("budget_id", bid, "cleared", cleared);
    }
}
