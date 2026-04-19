package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import com.johnanthony.ynab.client.YnabModels.Category;
import com.johnanthony.ynab.client.YnabModels.CategoryGroup;
import com.johnanthony.ynab.client.YnabModels.Month;
import com.johnanthony.ynab.client.YnabModels.Subtransaction;
import com.johnanthony.ynab.client.YnabModels.Transaction;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Historical / diagnostic query tools over the transaction history.
 * {@code findLastTransactions} is the quick "when did I last buy X"
 * lookup with auto-widening from 365d to 3 years on empty results.
 * {@code searchTransactions} is the structured filter (date range,
 * account, category, magnitude, text query). {@code spendingSummary}
 * aggregates over a window grouped by category / payee / month, with
 * net-by-category semantics (refunds reduce category totals; income
 * routed to {@code inflow_total}; transfers excluded). {@code getMonthBudget}
 * is the retrospective budget-vs-actual view for a given month.
 *
 * <p>Split-transaction handling is load-bearing across these tools:
 * splits are attributed to subtransaction categories when grouping by
 * category; the parent's payee always wins when grouping by payee.
 */
@Component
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

	private boolean matchesQuery(Transaction tx, String needle) {
		String lower = needle.toLowerCase();
		String p = tx.payeeName();
		String m = tx.memo();
		String c = tx.categoryName();
		return (p != null && p.toLowerCase().contains(lower)) ||
				(m != null && m.toLowerCase().contains(lower)) ||
				(c != null && c.toLowerCase().contains(lower));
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
			List<Transaction> hits = fetchAndMatch(bid, query, 365);
			if (hits.isEmpty()) {
				hits = fetchAndMatch(bid, query, 365 * 3);
			}

			hits.sort((t1, t2) -> {
				String d1 = t1.date() != null ? t1.date() : "";
				String d2 = t2.date() != null ? t2.date() : "";
				int c = d2.compareTo(d1);
				if (c != 0) return c;
				long a1 = Math.abs(t1.amount() != null ? t1.amount() : 0L);
				long a2 = Math.abs(t2.amount() != null ? t2.amount() : 0L);
				return Long.compare(a2, a1);
			});

			return hits.stream().limit(limit).map(utils::formatTransactionRow).toList();
		} catch (YnabError e) {
			return utils.errorFrom(e);
		}
	}

	private List<Transaction> fetchAndMatch(String bid, String query, int lookbackDays) {
		String since = LocalDate.now().minusDays(lookbackDays).toString();
		return client.getTransactionsSince(bid, since).stream()
				.filter(t -> !Boolean.TRUE.equals(t.deleted()) && matchesQuery(t, query))
				.collect(Collectors.toList());
	}

	@Tool(description = "Structured transaction search. Pass budget_id to target a specific budget. Filter by query (substring across payee/memo/category), start_date, end_date, account (UUID or name), category (UUID or name), min_amount, max_amount (magnitude-based, whole currency units), cleared (true = cleared or reconciled only, false = uncleared only), approved (true = approved only, false = needs-approval only), and limit (1-200).")
	public Object searchTransactions(
			@ToolParam(description = "UUID or 'last-used'", required = false) String budgetId,
			@ToolParam(description = "substring matched across payee/memo/category", required = false) String query,
			@ToolParam(description = "ISO YYYY-MM-DD", required = false) String startDate,
			@ToolParam(description = "ISO YYYY-MM-DD", required = false) String endDate,
			@ToolParam(description = "UUID or name substring", required = false) String account,
			@ToolParam(description = "UUID or name substring", required = false) String category,
			@ToolParam(description = "whole currency units", required = false) Double minAmount,
			@ToolParam(description = "whole currency units", required = false) Double maxAmount,
			@ToolParam(description = "true = cleared or reconciled only; false = uncleared only; omit for all", required = false) Boolean cleared,
			@ToolParam(description = "true = approved only; false = needs-approval only; omit for all", required = false) Boolean approved,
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
			List<Transaction> raw;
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

			List<Transaction> hits = new ArrayList<>();
			for (Transaction tx : raw) {
				if (Boolean.TRUE.equals(tx.deleted())) continue;
				String txnDate = tx.date() != null ? tx.date() : "";
				if (txnDate.compareTo(finalStartDate) < 0) continue;
				if (finalEndDate != null && txnDate.compareTo(finalEndDate) > 0) continue;

				long magnitude = Math.abs(tx.amount() != null ? tx.amount() : 0L);
				if (minMu != null && magnitude < minMu) continue;
				if (maxMu != null && magnitude > maxMu) continue;

				if (cleared != null) {
					boolean isCleared = "cleared".equals(tx.cleared()) || "reconciled".equals(tx.cleared());
					if (cleared != isCleared) continue;
				}
				if (approved != null) {
					boolean isApproved = Boolean.TRUE.equals(tx.approved());
					if (approved != isApproved) continue;
				}

				if (!needle.isEmpty() && !matchesQuery(tx, needle)) continue;
				hits.add(tx);
			}

			hits.sort((t1, t2) -> {
				String d1 = t1.date() != null ? t1.date() : "";
				String d2 = t2.date() != null ? t2.date() : "";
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
			List<Transaction> allTxns = client.getTransactionsSince(bid, start);
			List<CategoryGroup> categoryGroups = client.getCategories(bid);

			Set<String> incomeIds = new HashSet<>();
			for (CategoryGroup group : categoryGroups) {
				if (group.categories() != null) {
					for (Category cat : group.categories()) {
						if (INCOME_CATEGORY_NAMES.contains(cat.name()) && cat.id() != null) {
							incomeIds.add(cat.id());
						}
					}
				}
			}

			List<Transaction> inRange = new ArrayList<>();
			for (Transaction tx : allTxns) {
				if (Boolean.TRUE.equals(tx.deleted())) continue;
				if (tx.transferAccountId() != null) continue;
				String txnDate = tx.date() != null ? tx.date() : "";
				if (txnDate.compareTo(start) >= 0 && txnDate.compareTo(end) <= 0) {
					inRange.add(tx);
				}
			}

			if (filterPayee != null && !filterPayee.isEmpty()) {
				String fp = filterPayee.toLowerCase();
				inRange = inRange.stream().filter(t -> {
					String p = t.payeeName();
					return p != null && p.toLowerCase().contains(fp);
				}).toList();
			}

			Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
			long grandMu = 0;
			long inflowMu = 0;

			for (Transaction tx : inRange) {
				long amount = tx.amount() != null ? tx.amount() : 0L;

				if (incomeIds.contains(tx.categoryId())) {
					inflowMu += amount;
					continue;
				}

				List<Map.Entry<String, Long>> units;
				if ("month".equals(groupBy)) {
					String date = tx.date() != null ? tx.date() : "";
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

	private List<Map.Entry<String, Long>> attributeParent(Transaction tx, String key, String filterCategory) {
		String needle = filterCategory != null && !filterCategory.isEmpty() ? filterCategory.toLowerCase() : null;
		List<Subtransaction> subs = tx.subtransactions();
		long parentAmount = tx.amount() != null ? tx.amount() : 0L;

		if (subs != null && !subs.isEmpty() && "Split".equals(tx.categoryName())) {
			if (needle == null) return List.of(Map.entry(key, parentAmount));
			long matchingAmount = 0;
			for (Subtransaction sub : subs) {
				if (Boolean.TRUE.equals(sub.deleted())) continue;
				String subCat = sub.categoryName() != null ? sub.categoryName() : "";
				if (subCat.toLowerCase().contains(needle)) {
					matchingAmount += sub.amount() != null ? sub.amount() : 0L;
				}
			}
			if (matchingAmount == 0) return List.of();
			return List.of(Map.entry(key, matchingAmount));
		}

		if (needle != null) {
			String parentCat = tx.categoryName() != null ? tx.categoryName() : "";
			if (!parentCat.toLowerCase().contains(needle)) return List.of();
		}
		return List.of(Map.entry(key, parentAmount));
	}

	private List<Map.Entry<String, Long>> attributeChildren(Transaction tx, String groupBy, String filterCategory) {
		String needle = filterCategory != null && !filterCategory.isEmpty() ? filterCategory.toLowerCase() : null;
		List<Subtransaction> subs = tx.subtransactions();
		String parentPayee = tx.payeeName() != null ? tx.payeeName() : "";

		if (subs != null && !subs.isEmpty() && "Split".equals(tx.categoryName())) {
			List<Map.Entry<String, Long>> units = new ArrayList<>();
			for (Subtransaction sub : subs) {
				if (Boolean.TRUE.equals(sub.deleted())) continue;
				String subCat = sub.categoryName() != null ? sub.categoryName() : "";
				if (needle != null && !subCat.toLowerCase().contains(needle)) continue;

				String k = "category".equals(groupBy) ? subCat : parentPayee;
				long amount = sub.amount() != null ? sub.amount() : 0L;
				units.add(Map.entry(k, amount));
			}
			return units;
		}

		String parentCat = tx.categoryName() != null ? tx.categoryName() : "";
		if (needle != null && !parentCat.toLowerCase().contains(needle)) return List.of();

		String k = "category".equals(groupBy) ? parentCat : parentPayee;
		long amount = tx.amount() != null ? tx.amount() : 0L;
		return List.of(Map.entry(k, amount));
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
			Month raw = client.getMonth(bid, normalized);
			List<Map<String, Object>> catsOut = new ArrayList<>();
			if (raw != null && raw.categories() != null) {
				for (Category cat : raw.categories()) {
					if (Boolean.TRUE.equals(cat.deleted()) || Boolean.TRUE.equals(cat.hidden())) continue;
					if (MONTH_VIEW_SKIP_GROUPS.contains(cat.categoryGroupName())) continue;

					long balanceMu = cat.balance() != null ? cat.balance() : 0L;
					Map<String, Object> c = new LinkedHashMap<>();
					c.put("name", cat.name());
					c.put("group", cat.categoryGroupName());
					c.put("budgeted", utils.formatCurrency(cat.budgeted()));
					c.put("activity", utils.formatCurrency(cat.activity()));
					c.put("balance", utils.formatCurrency(balanceMu));
					c.put("overdrawn", balanceMu < 0);
					catsOut.add(c);
				}
			}

			Map<String, Object> out = new LinkedHashMap<>();
			out.put("month", raw != null ? raw.month() : null);
			out.put("income", utils.formatCurrency(raw != null ? raw.income() : null));
			out.put("budgeted", utils.formatCurrency(raw != null ? raw.budgeted() : null));
			out.put("activity", utils.formatCurrency(raw != null ? raw.activity() : null));
			out.put("to_be_budgeted", utils.formatCurrency(raw != null ? raw.toBeBudgeted() : null));
			out.put("age_of_money", raw != null ? raw.ageOfMoney() : null);
			out.put("categories", catsOut);
			return out;
		} catch (YnabError e) {
			return utils.errorFrom(e);
		}
	}
}
