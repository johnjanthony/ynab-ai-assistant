package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.*;

@Component
@SuppressWarnings("unchecked")
public class ForecastTools implements YnabToolBean {

    private final ToolUtils utils;
    private final YnabClient client;

    private static final Set<String> DEBT_ACCOUNT_TYPES = Set.of(
            "creditCard", "lineOfCredit", "mortgage", "autoLoan", 
            "studentLoan", "medicalDebt", "personalLoan", "otherDebt"
    );

    public ForecastTools(ToolUtils utils) {
        this.utils = utils;
        this.client = utils.getClient();
    }

    @Tool(description = "List upcoming scheduled transactions through today + days_ahead (1-365). Expands recurring frequencies. Pass budget_id to target a specific budget.")
    public Object listScheduledTransactions(
            @ToolParam(description = "UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.", required = false) String budgetId,
            @ToolParam(description = "1-365, default 30.", required = false) Integer daysAhead) {
        
        if (daysAhead == null) daysAhead = 30;
        if (daysAhead < 1 || daysAhead > 365) return utils.badInput("days_ahead must be between 1 and 365", "days_ahead");
        
        String bid = utils.resolveBudgetId(budgetId);
        if (bid == null) return utils.missingBudget();

        try {
            List<Map<String, Object>> scheduled = client.getScheduledTransactions(bid);
            LocalDate today = LocalDate.now();
            LocalDate throughDate = today.plusDays(daysAhead);

            List<Map<String, Object>> rows = new ArrayList<>();
            for (Map<String, Object> sch : scheduled) {
                if (Boolean.TRUE.equals(sch.get("deleted"))) continue;
                String dateNextStr = (String) sch.get("date_next");
                if (dateNextStr == null) dateNextStr = (String) sch.get("date_first");
                if (dateNextStr == null) continue;

                LocalDate dateNext;
                try {
                    dateNext = LocalDate.parse(dateNextStr);
                } catch (Exception e) {
                    continue;
                }

                String frequency = (String) sch.get("frequency");
                if (frequency == null || frequency.isEmpty()) frequency = "never";

                List<LocalDate> occurrences;
                try {
                    occurrences = utils.expandOccurrences(frequency, dateNext, throughDate);
                } catch (IllegalArgumentException e) {
                    continue;
                }

                for (LocalDate occ : occurrences) {
                    if (occ.isBefore(today)) continue;
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("occurs_on", occ.toString());
                    r.put("payee_name", sch.get("payee_name"));
                    r.put("category_name", sch.get("category_name"));
                    r.put("account_name", sch.get("account_name"));
                    r.put("amount", utils.formatCurrency(sch.get("amount")));
                    r.put("amount_milliunits", sch.getOrDefault("amount", 0L));
                    r.put("frequency", frequency);
                    r.put("memo", sch.get("memo"));
                    rows.add(r);
                }
            }

            rows.sort(Comparator.comparing(r -> (String) r.get("occurs_on")));
            return rows;
        } catch (YnabError e) {
            return utils.errorFrom(e);
        }
    }

    @Tool(description = "Project account balance(s) forward by applying scheduled transactions through through_date. Pass budget_id to target a specific budget. account (UUID or name) is optional; when omitted, projects all on-budget accounts. Returns per-account starting/ending/min balances and a below_zero flag.")
    public Object projectAccountBalance(
            @ToolParam(description = "ISO YYYY-MM-DD. Project through this date inclusive.", required = true) String throughDate,
            @ToolParam(description = "UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.", required = false) String budgetId,
            @ToolParam(description = "UUID or name substring. If omitted, projects all on-budget, non-closed, non-deleted accounts.", required = false) String account) {
        
        String bid = utils.resolveBudgetId(budgetId);
        if (bid == null) return utils.missingBudget();

        LocalDate throughD;
        try {
            throughDate = utils.parseDate(throughDate);
            throughD = LocalDate.parse(throughDate);
        } catch (Exception e) {
            return utils.badInput(e.getMessage(), "through_date");
        }

        try {
            List<Map<String, Object>> accountsRaw = client.getAccounts(bid);
            List<Map<String, Object>> scheduled = client.getScheduledTransactions(bid);

            Set<String> projectedIds = new HashSet<>();
            if (account != null && !account.isEmpty()) {
                var r = utils.resolveAccount(account, bid);
                if (r.error() != null) return r.error();
                projectedIds.add(r.id());
            } else {
                for (Map<String, Object> a : accountsRaw) {
                    if (!Boolean.TRUE.equals(a.get("closed")) && !Boolean.TRUE.equals(a.get("deleted")) && Boolean.TRUE.equals(a.get("on_budget"))) {
                        projectedIds.add((String) a.get("id"));
                    }
                }
            }

            if (projectedIds.isEmpty()) return List.of();

            Map<String, Map<String, Object>> accountMeta = new HashMap<>();
            for (Map<String, Object> a : accountsRaw) {
                if (projectedIds.contains(a.get("id"))) accountMeta.put((String) a.get("id"), a);
            }

            Map<String, Long> balances = new HashMap<>();
            Map<String, Long> starting = new HashMap<>();
            Map<String, Long> minBalance = new HashMap<>();
            Map<String, String> minDate = new HashMap<>();
            Map<String, String> belowZeroFirst = new HashMap<>();
            Map<String, Integer> applied = new HashMap<>();

            String todayStr = LocalDate.now().toString();
            for (String aid : projectedIds) {
                long bal = ((Number) accountMeta.get(aid).getOrDefault("balance", 0L)).longValue();
                balances.put(aid, bal);
                starting.put(aid, bal);
                minBalance.put(aid, bal);
                minDate.put(aid, todayStr);
                belowZeroFirst.put(aid, null);
                applied.put(aid, 0);
            }

            List<Map.Entry<LocalDate, Map<String, Object>>> events = new ArrayList<>();
            for (Map<String, Object> sch : scheduled) {
                if (Boolean.TRUE.equals(sch.get("deleted"))) continue;
                String acct = (String) sch.get("account_id");
                String xfer = (String) sch.get("transfer_account_id");
                if (!projectedIds.contains(acct) && !projectedIds.contains(xfer)) continue;

                String dateNextStr = (String) sch.get("date_next");
                if (dateNextStr == null) dateNextStr = (String) sch.get("date_first");
                if (dateNextStr == null) continue;

                LocalDate dateNext;
                try {
                    dateNext = LocalDate.parse(dateNextStr);
                } catch (Exception e) {
                    continue;
                }

                String frequency = (String) sch.get("frequency");
                if (frequency == null || frequency.isEmpty()) frequency = "never";

                List<LocalDate> occurrences;
                try {
                    occurrences = utils.expandOccurrences(frequency, dateNext, throughD);
                } catch (IllegalArgumentException e) {
                    continue;
                }

                LocalDate today = LocalDate.now();
                for (LocalDate occ : occurrences) {
                    if (occ.isBefore(today)) continue;
                    events.add(Map.entry(occ, sch));
                }
            }

            events.sort(Map.Entry.comparingByKey());

            for (Map.Entry<LocalDate, Map<String, Object>> ev : events) {
                LocalDate occ = ev.getKey();
                Map<String, Object> sch = ev.getValue();
                long amount = ((Number) sch.getOrDefault("amount", 0L)).longValue();
                String acct = (String) sch.get("account_id");
                String xfer = (String) sch.get("transfer_account_id");
                String iso = occ.toString();

                if (projectedIds.contains(acct)) {
                    balances.put(acct, balances.get(acct) + amount);
                    applied.put(acct, applied.get(acct) + 1);
                    if (balances.get(acct) < minBalance.get(acct)) {
                        minBalance.put(acct, balances.get(acct));
                        minDate.put(acct, iso);
                    }
                    if (balances.get(acct) < 0 && belowZeroFirst.get(acct) == null) {
                        belowZeroFirst.put(acct, iso);
                    }
                }
                if (projectedIds.contains(xfer)) {
                    balances.put(xfer, balances.get(xfer) - amount);
                    applied.put(xfer, applied.get(xfer) + 1);
                    if (balances.get(xfer) < minBalance.get(xfer)) {
                        minBalance.put(xfer, balances.get(xfer));
                        minDate.put(xfer, iso);
                    }
                    if (balances.get(xfer) < 0 && belowZeroFirst.get(xfer) == null) {
                        belowZeroFirst.put(xfer, iso);
                    }
                }
            }

            List<Map<String, Object>> rows = new ArrayList<>();
            for (String aid : projectedIds) {
                Map<String, Object> a = accountMeta.get(aid);
                boolean isDebt = DEBT_ACCOUNT_TYPES.contains(a.get("type"));
                boolean belowZero = !isDebt && minBalance.get(aid) < 0;

                Map<String, Object> r = new LinkedHashMap<>();
                r.put("account_id", aid);
                r.put("account_name", a.get("name"));
                r.put("starting_balance", utils.formatCurrency(starting.get(aid)));
                r.put("starting_balance_milliunits", starting.get(aid));
                r.put("ending_balance", utils.formatCurrency(balances.get(aid)));
                r.put("ending_balance_milliunits", balances.get(aid));
                r.put("min_balance", utils.formatCurrency(minBalance.get(aid)));
                r.put("min_balance_milliunits", minBalance.get(aid));
                r.put("min_balance_date", minDate.get(aid));
                r.put("below_zero", belowZero);
                r.put("below_zero_first_date", belowZero ? belowZeroFirst.get(aid) : null);
                r.put("applied_transaction_count", applied.get(aid));
                rows.add(r);
            }

            rows.sort(Comparator.comparing(r -> (String) r.getOrDefault("account_name", "")));
            return rows;
        } catch (YnabError e) {
            return utils.errorFrom(e);
        }
    }
}
