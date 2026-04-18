package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Component
@SuppressWarnings("unchecked")
public class ForensicsTools implements YnabToolBean {

    private final ToolUtils utils;
    private final YnabClient client;

    private static final Set<String> INCOME_CATEGORY_NAMES = Set.of(
            "Inflow: Ready to Assign", "Inflow: For Next Month"
    );

    private static final Set<String> MONTH_VIEW_SKIP_GROUPS = Set.of(
            "Internal Master Category"
    );

    public ForensicsTools(ToolUtils utils) {
        this.utils = utils;
        this.client = utils.getClient();
    }

    private boolean matchesQuery(Map<String, Object> tx, String needle) {
        String lower = needle.toLowerCase();
        for (String field : List.of("payee_name", "memo", "category_name")) {
            String value = (String) tx.get(field);
            if (value != null && value.toLowerCase().contains(lower)) {
                return true;
            }
        }
        return false;
    }

    @Tool(description = "Find the most recent transactions whose payee_name, memo, or category_name contains query (case-insensitive). Searches the last 365 days, widens to 3 years if zero hits. limit controls max results returned (default 5). Pass budget_id to target a specific budget.")
    public Object findLastTransactions(
            @ToolParam(description = "substring to match; required, non-empty.", required = true) String query,
            @ToolParam(description = "UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.", required = false) String budgetId,
            @ToolParam(description = "1-50, default 5.", required = false) Integer limit) {
        if (query == null || query.trim().isEmpty()) return utils.badInput("query must be a non-empty string", "query");
        if (limit == null) limit = 5;
        if (limit < 1 || limit > 50) return utils.badInput("limit must be between 1 and 50", "limit");
        
        String bid = utils.resolveBudgetId(budgetId);
        if (bid == null) return utils.missingBudget();

        try {
            List<Map<String, Object>> hits = fetchAndMatch(bid, query, 365);
            if (hits.isEmpty()) {
                hits = fetchAndMatch(bid, query, 365 * 3);
            }
            
            hits.sort((t1, t2) -> {
                String d1 = (String) t1.getOrDefault("date", "");
                String d2 = (String) t2.getOrDefault("date", "");
                int c = d2.compareTo(d1); // Descending
                if (c != 0) return c;
                long a1 = Math.abs(((Number) t1.getOrDefault("amount", 0)).longValue());
                long a2 = Math.abs(((Number) t2.getOrDefault("amount", 0)).longValue());
                return Long.compare(a2, a1); // Descending magnitude
            });
            
            return hits.stream().limit(limit).map(utils::formatTransactionRow).toList();
        } catch (YnabError e) {
            return utils.errorFrom(e);
        }
    }

    private List<Map<String, Object>> fetchAndMatch(String bid, String query, int lookbackDays) {
        String since = LocalDate.now().minusDays(lookbackDays).toString();
        List<Map<String, Object>> txns = client.getTransactionsSince(bid, since);
        return txns.stream()
                .filter(t -> !Boolean.TRUE.equals(t.get("deleted")) && matchesQuery(t, query))
                .collect(Collectors.toList());
    }

    @Tool(description = "Structured transaction search. Pass budget_id to target a specific budget. Filter by query (substring across payee/memo/category), start_date, end_date, account (UUID or name), category (UUID or name), min_amount, max_amount (magnitude-based, whole currency units), and limit (1-200).")
    public Object searchTransactions(
            @ToolParam(description = "UUID or 'last-used'", required = false) String budgetId,
            @ToolParam(description = "substring matched across payee/memo/category", required = false) String query,
            @ToolParam(description = "ISO YYYY-MM-DD", required = false) String startDate,
            @ToolParam(description = "ISO YYYY-MM-DD", required = false) String endDate,
            @ToolParam(description = "UUID or name substring", required = false) String account,
            @ToolParam(description = "UUID or name substring", required = false) String category,
            @ToolParam(description = "whole currency units", required = false) Double minAmount,
            @ToolParam(description = "whole currency units", required = false) Double maxAmount,
            @ToolParam(description = "1-200, default 50", required = false) Integer limit) {
        
        if (limit == null) limit = 50;
        if (limit < 1 || limit > 200) return utils.badInput("limit must be between 1 and 200", "limit");
        
        String bid = utils.resolveBudgetId(budgetId);
        if (bid == null) return utils.missingBudget();

        if (startDate == null || startDate.isEmpty()) {
            startDate = LocalDate.now().minusDays(365).toString();
        }
        try {
            startDate = utils.parseDate(startDate);
        } catch (Exception e) {
            return utils.badInput(e.getMessage(), "start_date");
        }
        
        if (endDate != null && !endDate.isEmpty()) {
            try {
                endDate = utils.parseDate(endDate);
            } catch (Exception e) {
                return utils.badInput(e.getMessage(), "end_date");
            }
            if (endDate.compareTo(startDate) < 0) return utils.badInput("end_date must be >= start_date", "end_date");
        } else {
            endDate = null;
        }

        String accountId = null;
        String categoryId = null;
        if (account != null && !account.isEmpty()) {
            var r = utils.resolveAccount(account, bid);
            if (r.error() != null) return r.error();
            accountId = r.id();
        }
        if (category != null && !category.isEmpty()) {
            var r = utils.resolveCategory(category, bid);
            if (r.error() != null) return r.error();
            categoryId = r.id();
        }

        try {
            List<Map<String, Object>> raw;
            if (accountId != null) {
                raw = client.getAccountTransactions(bid, accountId, startDate);
            } else if (categoryId != null) {
                raw = client.getCategoryTransactions(bid, categoryId, startDate);
            } else {
                raw = client.getTransactionsSince(bid, startDate);
            }

            Long minMu = minAmount == null ? null : Math.round(minAmount * 1000);
            Long maxMu = maxAmount == null ? null : Math.round(maxAmount * 1000);
            String needle = query == null ? "" : query.trim().toLowerCase();
            String finalStartDate = startDate;
            String finalEndDate = endDate;

            List<Map<String, Object>> hits = new ArrayList<>();
            for (Map<String, Object> tx : raw) {
                if (Boolean.TRUE.equals(tx.get("deleted"))) continue;
                String txnDate = (String) tx.getOrDefault("date", "");
                if (txnDate.compareTo(finalStartDate) < 0) continue;
                if (finalEndDate != null && txnDate.compareTo(finalEndDate) > 0) continue;
                
                long magnitude = Math.abs(((Number) tx.getOrDefault("amount", 0)).longValue());
                if (minMu != null && magnitude < minMu) continue;
                if (maxMu != null && magnitude > maxMu) continue;
                
                if (!needle.isEmpty()) {
                    String p = (String) tx.get("payee_name");
                    String m = (String) tx.get("memo");
                    String c = (String) tx.get("category_name");
                    boolean match = (p != null && p.toLowerCase().contains(needle)) ||
                                    (m != null && m.toLowerCase().contains(needle)) ||
                                    (c != null && c.toLowerCase().contains(needle));
                    if (!match) continue;
                }
                hits.add(tx);
            }

            hits.sort((t1, t2) -> {
                String d1 = (String) t1.getOrDefault("date", "");
                String d2 = (String) t2.getOrDefault("date", "");
                return d2.compareTo(d1);
            });
            return hits.stream().limit(limit).map(utils::formatTransactionRow).toList();
        } catch (YnabError e) {
            return utils.errorFrom(e);
        }
    }

    @Tool(description = "Aggregate spending over a date range. Pass budget_id to target a specific budget. group_by = 'category' | 'payee' | 'month'. filter_category and filter_payee narrow results by category or payee name. filter_month (YYYY-MM) is a shortcut that overrides start_date / end_date. Net-by-category semantics: refunds reduce category totals; income goes to inflow_total; transfers excluded.")
    public Object spendingSummary(
            @ToolParam(description = "ISO YYYY-MM-DD", required = false) String startDate,
            @ToolParam(description = "ISO YYYY-MM-DD", required = false) String endDate,
            @ToolParam(description = "'category' | 'payee' | 'month'. Default 'category'.", required = false) String groupBy,
            @ToolParam(description = "UUID or 'last-used'", required = false) String budgetId,
            @ToolParam(description = "optional substring match", required = false) String filterCategory,
            @ToolParam(description = "optional substring match", required = false) String filterPayee,
            @ToolParam(description = "YYYY-MM shortcut; overrides start_date/end_date.", required = false) String filterMonth) {
        
        if (groupBy == null || groupBy.isEmpty()) groupBy = "category";
        if (!Set.of("category", "payee", "month").contains(groupBy)) {
            return utils.badInput("group_by must be 'category', 'payee', or 'month'", "group_by");
        }
        
        String bid = utils.resolveBudgetId(budgetId);
        if (bid == null) return utils.missingBudget();

        String start, end;
        if (filterMonth != null && !filterMonth.isEmpty()) {
            if (!filterMonth.matches("^\\d{4}-\\d{2}$")) return utils.badInput("filter_month must be YYYY-MM", "filter_month");
            try {
                YearMonth ym = YearMonth.parse(filterMonth, DateTimeFormatter.ofPattern("yyyy-MM"));
                start = ym.atDay(1).toString();
                end = ym.atEndOfMonth().toString();
            } catch (Exception e) {
                return utils.badInput(e.getMessage(), "filter_month");
            }
        } else {
            if (startDate == null || endDate == null) return utils.badInput("start_date and end_date are required (unless filter_month is given)", "start_date");
            try {
                start = utils.parseDate(startDate);
                end = utils.parseDate(endDate);
            } catch (Exception e) {
                return utils.badInput(e.getMessage(), e.getMessage().contains("start") ? "start_date" : "end_date");
            }
            if (start.compareTo(end) > 0) return utils.badInput("start_date must be <= end_date", "start_date");
        }

        try {
            List<Map<String, Object>> allTxns = client.getTransactionsSince(bid, start);
            List<Map<String, Object>> categoryGroups = client.getCategories(bid);
            
            Set<String> incomeIds = new HashSet<>();
            for (Map<String, Object> group : categoryGroups) {
                List<Map<String, Object>> cats = (List<Map<String, Object>>) group.get("categories");
                if (cats != null) {
                    for (Map<String, Object> cat : cats) {
                        if (INCOME_CATEGORY_NAMES.contains(cat.get("name")) && cat.get("id") != null) {
                            incomeIds.add((String) cat.get("id"));
                        }
                    }
                }
            }

            List<Map<String, Object>> inRange = new ArrayList<>();
            for (Map<String, Object> tx : allTxns) {
                if (Boolean.TRUE.equals(tx.get("deleted"))) continue;
                if (tx.get("transfer_account_id") != null) continue;
                String txnDate = (String) tx.getOrDefault("date", "");
                if (txnDate.compareTo(start) >= 0 && txnDate.compareTo(end) <= 0) {
                    inRange.add(tx);
                }
            }

            if (filterPayee != null && !filterPayee.isEmpty()) {
                String fp = filterPayee.toLowerCase();
                inRange = inRange.stream().filter(t -> {
                    String p = (String) t.get("payee_name");
                    return p != null && p.toLowerCase().contains(fp);
                }).toList();
            }

            Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
            long grandMu = 0;
            long inflowMu = 0;

            for (Map<String, Object> tx : inRange) {
                String catId = (String) tx.get("category_id");
                long amount = ((Number) tx.getOrDefault("amount", 0)).longValue();
                
                if (incomeIds.contains(catId)) {
                    inflowMu += amount;
                    continue;
                }

                List<Map.Entry<String, Long>> units;
                if ("month".equals(groupBy)) {
                    String date = (String) tx.getOrDefault("date", "");
                    String key = date.length() >= 7 ? date.substring(0, 7) : date;
                    units = attributeParent(tx, key, filterCategory);
                } else {
                    units = attributeChildren(tx, groupBy, filterCategory);
                }

                for (Map.Entry<String, Long> u : units) {
                    String groupKey = u.getKey();
                    long signedAmount = u.getValue();
                    if (groupKey == null || groupKey.isEmpty()) {
                        if ("category".equals(groupBy)) groupKey = "(Uncategorized)";
                        else if ("payee".equals(groupBy)) groupKey = "(No Payee)";
                        else continue;
                    }

                    Map<String, Object> row = rows.computeIfAbsent(groupKey, k -> {
                        Map<String, Object> r = new LinkedHashMap<>();
                        r.put("key", k);
                        r.put("total_milliunits", 0L);
                        r.put("count", 0);
                        return r;
                    });
                    
                    row.put("total_milliunits", ((long) row.get("total_milliunits")) + signedAmount);
                    row.put("count", ((int) row.get("count")) + 1);
                    grandMu += signedAmount;
                }
            }

            List<Map<String, Object>> outRows = new ArrayList<>();
            for (Map.Entry<String, Map<String, Object>> e : rows.entrySet()) {
                Map<String, Object> row = e.getValue();
                long displayMu = -((long) row.get("total_milliunits"));
                Map<String, Object> outRow = new LinkedHashMap<>();
                outRow.put("key", e.getKey());
                outRow.put("total", utils.formatCurrency(displayMu));
                outRow.put("total_milliunits", displayMu);
                outRow.put("count", row.get("count"));
                outRows.add(outRow);
            }

            if ("month".equals(groupBy)) {
                outRows.sort(Comparator.comparing(r -> (String) r.get("key")));
            } else {
                outRows.sort((r1, r2) -> Long.compare((long) r2.get("total_milliunits"), (long) r1.get("total_milliunits")));
            }

            long grandDisplayMu = -grandMu;
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("group_by", groupBy);
            result.put("start_date", start);
            result.put("end_date", end);
            result.put("rows", outRows);
            result.put("grand_total", utils.formatCurrency(grandDisplayMu));
            result.put("grand_total_milliunits", grandDisplayMu);
            result.put("inflow_total", utils.formatCurrency(inflowMu));
            result.put("inflow_total_milliunits", inflowMu);
            return result;
        } catch (YnabError e) {
            return utils.errorFrom(e);
        }
    }

    private List<Map.Entry<String, Long>> attributeParent(Map<String, Object> tx, String key, String filterCategory) {
        String needle = filterCategory != null && !filterCategory.isEmpty() ? filterCategory.toLowerCase() : null;
        List<Map<String, Object>> subs = (List<Map<String, Object>>) tx.get("subtransactions");
        
        if (subs != null && !subs.isEmpty() && "Split".equals(tx.get("category_name"))) {
            if (needle == null) return List.of(Map.entry(key, ((Number) tx.getOrDefault("amount", 0)).longValue()));
            long matchingAmount = 0;
            for (Map<String, Object> sub : subs) {
                if (Boolean.TRUE.equals(sub.get("deleted"))) continue;
                String subCat = strOrEmpty(sub, "category_name");
                if (subCat.toLowerCase().contains(needle)) {
                    matchingAmount += ((Number) sub.getOrDefault("amount", 0)).longValue();
                }
            }
            if (matchingAmount == 0) return List.of();
            return List.of(Map.entry(key, matchingAmount));
        }

        if (needle != null) {
            String parentCat = strOrEmpty(tx, "category_name");
            if (!parentCat.toLowerCase().contains(needle)) return List.of();
        }
        return List.of(Map.entry(key, ((Number) tx.getOrDefault("amount", 0)).longValue()));
    }

    private List<Map.Entry<String, Long>> attributeChildren(Map<String, Object> tx, String groupBy, String filterCategory) {
        String needle = filterCategory != null && !filterCategory.isEmpty() ? filterCategory.toLowerCase() : null;
        List<Map<String, Object>> subs = (List<Map<String, Object>>) tx.get("subtransactions");

        if (subs != null && !subs.isEmpty() && "Split".equals(tx.get("category_name"))) {
            List<Map.Entry<String, Long>> units = new ArrayList<>();
            for (Map<String, Object> sub : subs) {
                if (Boolean.TRUE.equals(sub.get("deleted"))) continue;
                String subCat = strOrEmpty(sub, "category_name");
                if (needle != null && !subCat.toLowerCase().contains(needle)) continue;

                String k = "category".equals(groupBy) ? subCat : strOrEmpty(tx, "payee_name");
                units.add(Map.entry(k, ((Number) sub.getOrDefault("amount", 0)).longValue()));
            }
            return units;
        }

        String parentCat = strOrEmpty(tx, "category_name");
        if (needle != null && !parentCat.toLowerCase().contains(needle)) return List.of();

        String k = "category".equals(groupBy) ? parentCat : strOrEmpty(tx, "payee_name");
        return List.of(Map.entry(k, ((Number) tx.getOrDefault("amount", 0)).longValue()));
    }

    private static String strOrEmpty(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v == null ? "" : v.toString();
    }

    @Tool(description = "Retrospective budget-vs-actual for a month. month accepts YYYY-MM, YYYY-MM-01, or 'current'. Pass budget_id to target a specific budget.")
    public Object getMonthBudget(
            @ToolParam(description = "'YYYY-MM', 'YYYY-MM-01', or 'current'.", required = true) String month,
            @ToolParam(description = "UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.", required = false) String budgetId) {
        String bid = utils.resolveBudgetId(budgetId);
        if (bid == null) return utils.missingBudget();

        String normalized;
        try {
            normalized = utils.parseMonth(month);
        } catch (Exception e) {
            return utils.badInput(e.getMessage(), "month");
        }

        try {
            Map<String, Object> raw = client.getMonth(bid, normalized);
            List<Map<String, Object>> catsOut = new ArrayList<>();
            List<Map<String, Object>> categories = (List<Map<String, Object>>) raw.get("categories");
            if (categories != null) {
                for (Map<String, Object> cat : categories) {
                    if (Boolean.TRUE.equals(cat.get("deleted")) || Boolean.TRUE.equals(cat.get("hidden"))) continue;
                    if (MONTH_VIEW_SKIP_GROUPS.contains(cat.get("category_group_name"))) continue;
                    
                    long balanceMu = ((Number) cat.getOrDefault("balance", 0)).longValue();
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("name", cat.get("name"));
                    c.put("group", cat.get("category_group_name"));
                    c.put("budgeted", utils.formatCurrency(cat.get("budgeted")));
                    c.put("activity", utils.formatCurrency(cat.get("activity")));
                    c.put("balance", utils.formatCurrency(balanceMu));
                    c.put("overdrawn", balanceMu < 0);
                    catsOut.add(c);
                }
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("month", raw.get("month"));
            out.put("income", utils.formatCurrency(raw.get("income")));
            out.put("budgeted", utils.formatCurrency(raw.get("budgeted")));
            out.put("activity", utils.formatCurrency(raw.get("activity")));
            out.put("to_be_budgeted", utils.formatCurrency(raw.get("to_be_budgeted")));
            out.put("age_of_money", raw.get("age_of_money"));
            out.put("categories", catsOut);
            return out;
        } catch (YnabError e) {
            return utils.errorFrom(e);
        }
    }
}
