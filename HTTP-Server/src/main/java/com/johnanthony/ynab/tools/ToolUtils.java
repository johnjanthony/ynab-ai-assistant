package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

@Component
@SuppressWarnings("unchecked")
public class ToolUtils {

    private final YnabClient ynabClient;
    private final String defaultBudgetId;

    private static final Set<String> SYSTEM_CATEGORY_GROUPS = Set.of(
            "Credit Card Payments", "Internal Master Category", "Hidden Categories"
    );

    public ToolUtils(YnabClient ynabClient, @Value("${ynab.default-budget-id:}") String defaultBudgetId) {
        this.ynabClient = ynabClient;
        this.defaultBudgetId = defaultBudgetId;
    }

    public YnabClient getClient() {
        return ynabClient;
    }

    public String getExportDir(@Value("${ynab.export-dir:C:/Work/YNAB/exports}") String exportDir) {
        return exportDir;
    }

    public String resolveBudgetId(String budgetId) {
        if (budgetId != null && !budgetId.isEmpty() && !budgetId.equals("last-used")) {
            return budgetId;
        }
        if (defaultBudgetId != null && !defaultBudgetId.isEmpty()) {
            return defaultBudgetId;
        }
        return null;
    }

    public Map<String, Object> missingBudget() {
        return badInput("No budget_id was provided and YNAB_DEFAULT_BUDGET_ID is not set. " +
                "Call list_budgets() to see available budgets, or set YNAB_DEFAULT_BUDGET_ID in the server env.", "budget_id");
    }

    public Map<String, Object> badInput(String message, String field) {
        return badInput(message, field, null);
    }

    public Map<String, Object> badInput(String message, String field, List<String> candidates) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("type", "BadInput");
        err.put("message", message);
        if (field != null) err.put("field", field);
        if (candidates != null) err.put("candidates", candidates);
        return Map.of("error", err);
    }

    public Map<String, Object> errorFrom(Exception exc) {
        String type = "UpstreamError";
        if (exc instanceof YnabError.InvalidTokenError) type = "InvalidToken";
        else if (exc instanceof YnabError.NotFoundError) type = "NotFound";
        else if (exc instanceof YnabError.RateLimitError) type = "RateLimit";
        
        return Map.of("error", Map.of("type", type, "message", exc.getMessage()));
    }

    public String formatCurrency(Object milliunits) {
        if (milliunits == null) return "$0.00";
        double amount = ((Number) milliunits).doubleValue() / 1000.0;
        if (amount < 0) {
            return String.format("-$%,.2f", Math.abs(amount));
        }
        return String.format("$%,.2f", amount);
    }

    public String parseDate(String value) {
        if (value == null || !value.matches("^\\d{4}-\\d{2}-\\d{2}$")) {
            throw new IllegalArgumentException("Date must be YYYY-MM-DD, got: " + value);
        }
        try {
            LocalDate.parse(value);
        } catch (DateTimeParseException exc) {
            throw new IllegalArgumentException("Invalid calendar date: " + value + " (" + exc.getMessage() + ")", exc);
        }
        return value;
    }

    public String parseMonth(String value) {
        if ("current".equals(value)) return "current";
        if (value != null && value.matches("^\\d{4}-\\d{2}-01$")) {
            return parseDate(value);
        }
        if (value != null && value.matches("^\\d{4}-\\d{2}$")) {
            return parseDate(value + "-01");
        }
        throw new IllegalArgumentException("Month must be 'current', YYYY-MM, or YYYY-MM-01 (day must be 01); got: " + value);
    }

    public record ResolveResult(String id, String name, Map<String, Object> error) {}

    public ResolveResult resolveAccount(String value, String budgetId) {
        if (value.matches("(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")) {
            return new ResolveResult(value, null, null);
        }
        List<Map<String, String>> accounts = new ArrayList<>();
        for (Map<String, Object> a : ynabClient.getAccounts(budgetId)) {
            if (Boolean.TRUE.equals(a.get("deleted")) || Boolean.TRUE.equals(a.get("closed"))) continue;
            accounts.add(Map.of("id", (String) a.get("id"), "name", (String) a.get("name")));
        }
        for (Map<String, String> a : accounts) {
            if (a.get("id").equals(value)) return new ResolveResult(a.get("id"), a.get("name"), null);
        }
        String lower = value.toLowerCase();
        List<Map<String, String>> matches = accounts.stream().filter(a -> a.get("name").toLowerCase().contains(lower)).toList();
        if (matches.size() == 1) return new ResolveResult(matches.get(0).get("id"), matches.get(0).get("name"), null);
        
        List<String> candidates = (matches.isEmpty() ? accounts : matches).stream().map(a -> a.get("name")).limit(10).toList();
        String msg = matches.isEmpty() ? "No account matched '" + value + "'." : "Account '" + value + "' matched " + matches.size() + " accounts.";
        return new ResolveResult(null, null, badInput(msg, "account", candidates));
    }

    public ResolveResult resolveCategory(String value, String budgetId) {
        if (value.matches("(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")) {
            return new ResolveResult(value, null, null);
        }
        List<Map<String, String>> categories = new ArrayList<>();
        for (Map<String, Object> group : ynabClient.getCategories(budgetId)) {
            if (Boolean.TRUE.equals(group.get("deleted")) || Boolean.TRUE.equals(group.get("hidden"))) continue;
            if (SYSTEM_CATEGORY_GROUPS.contains(group.get("name"))) continue;
            List<Map<String, Object>> cats = (List<Map<String, Object>>) group.get("categories");
            if (cats == null) continue;
            for (Map<String, Object> cat : cats) {
                if (Boolean.TRUE.equals(cat.get("deleted")) || Boolean.TRUE.equals(cat.get("hidden"))) continue;
                categories.add(Map.of("id", (String) cat.get("id"), "name", (String) cat.get("name")));
            }
        }
        for (Map<String, String> c : categories) {
            if (c.get("id").equals(value)) return new ResolveResult(c.get("id"), c.get("name"), null);
        }
        String lower = value.toLowerCase();
        List<Map<String, String>> matches = categories.stream().filter(c -> c.get("name").toLowerCase().contains(lower)).toList();
        if (matches.size() == 1) return new ResolveResult(matches.get(0).get("id"), matches.get(0).get("name"), null);
        
        List<String> candidates = (matches.isEmpty() ? categories : matches).stream().map(c -> c.get("name")).limit(10).toList();
        String msg = matches.isEmpty() ? "No category matched '" + value + "'." : "Category '" + value + "' matched " + matches.size() + " categories.";
        return new ResolveResult(null, null, badInput(msg, "category", candidates));
    }

    public Map<String, Object> formatTransactionRow(Map<String, Object> raw) {
        String clearedStr = (String) raw.get("cleared");
        if (clearedStr == null) clearedStr = "";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", raw.get("date"));
        out.put("payee_name", raw.get("payee_name"));
        out.put("memo", raw.get("memo"));
        out.put("category_name", raw.get("category_name"));
        out.put("account_name", raw.get("account_name"));
        out.put("amount", formatCurrency(raw.get("amount")));
        out.put("cleared", "cleared".equals(clearedStr) || "reconciled".equals(clearedStr));
        out.put("approved", Boolean.TRUE.equals(raw.get("approved")));
        return out;
    }

    private static final Map<String, Integer> FIXED_DAY_STEPS = Map.of("daily", 1, "weekly", 7, "everyOtherWeek", 14, "every4Weeks", 28);
    private static final Map<String, Integer> FIXED_MONTH_STEPS = Map.of(
            "monthly", 1, "everyOtherMonth", 2, "every3Months", 3, "every4Months", 4, "twiceAYear", 6, "yearly", 12, "everyOtherYear", 24
    );

    public List<LocalDate> expandOccurrences(String frequency, LocalDate dateNext, LocalDate throughDate) {
        if (dateNext.isAfter(throughDate)) return List.of();
        if ("never".equals(frequency)) return List.of(dateNext);
        
        if (FIXED_DAY_STEPS.containsKey(frequency)) {
            int stepDays = FIXED_DAY_STEPS.get(frequency);
            List<LocalDate> occurrences = new ArrayList<>();
            LocalDate current = dateNext;
            while (!current.isAfter(throughDate)) {
                occurrences.add(current);
                current = current.plusDays(stepDays);
            }
            return occurrences;
        }
        
        if (FIXED_MONTH_STEPS.containsKey(frequency)) {
            int stepMonths = FIXED_MONTH_STEPS.get(frequency);
            List<LocalDate> occurrences = new ArrayList<>();
            int i = 0;
            while (true) {
                LocalDate target = dateNext.plusMonths((long) stepMonths * i);
                if (target.isAfter(throughDate)) break;
                occurrences.add(target);
                i++;
            }
            return occurrences;
        }
        
        if ("twiceAMonth".equals(frequency)) {
            List<LocalDate> occurrences = new ArrayList<>();
            int i = 0;
            while (true) {
                LocalDate anchor = dateNext.plusMonths(i);
                if (anchor.isAfter(throughDate)) break;
                occurrences.add(anchor);
                LocalDate pairSecond = anchor.plusDays(15);
                if (!pairSecond.isAfter(throughDate)) {
                    occurrences.add(pairSecond);
                }
                i++;
            }
            return occurrences;
        }
        
        throw new IllegalArgumentException("Unknown frequency: " + frequency);
    }
}
