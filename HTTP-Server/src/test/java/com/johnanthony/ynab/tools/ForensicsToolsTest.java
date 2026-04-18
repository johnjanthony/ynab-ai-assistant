package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ForensicsToolsTest {

	private static final String DEFAULT_BUDGET = "default-budget";

	private YnabClient client;
	private ForensicsTools tools;

	@BeforeEach
	void setUp() {
		client = mock(YnabClient.class);
		tools = new ForensicsTools(new ToolUtils(client, DEFAULT_BUDGET));
	}

	private static Map<String, Object> m(Object... kv) {
		Map<String, Object> out = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2) {
			out.put((String) kv[i], kv[i + 1]);
		}
		return out;
	}

	private static Map<String, Object> tx(String date, long amount, String payee, String memo, String categoryId, String categoryName) {
		Map<String, Object> t = new HashMap<>();
		t.put("date", date);
		t.put("amount", amount);
		t.put("payee_name", payee);
		t.put("memo", memo);
		t.put("category_id", categoryId);
		t.put("category_name", categoryName);
		t.put("account_name", "A");
		t.put("cleared", "cleared");
		t.put("approved", true);
		t.put("deleted", false);
		t.put("transfer_account_id", null);
		t.put("subtransactions", List.of());
		return t;
	}

	private static Map<String, Object> splitTx(String date, long parentAmount, String payee, List<Map<String, Object>> subs) {
		Map<String, Object> t = new HashMap<>();
		t.put("date", date);
		t.put("amount", parentAmount);
		t.put("payee_name", payee);
		t.put("memo", null);
		t.put("category_id", null);
		t.put("category_name", "Split");
		t.put("account_name", "A");
		t.put("cleared", "cleared");
		t.put("approved", true);
		t.put("deleted", false);
		t.put("transfer_account_id", null);
		t.put("subtransactions", subs);
		return t;
	}

	private static Map<String, Object> sub(long amount, String categoryName, String categoryId) {
		Map<String, Object> s = new HashMap<>();
		s.put("amount", amount);
		s.put("category_name", categoryName);
		s.put("category_id", categoryId);
		s.put("deleted", false);
		return s;
	}

	// ---- findLastTransactions ----

	@Test
	@DisplayName("findLastTransactions: case-insensitive substring match on payee_name")
	void findLastTransactionsMatchesPayee() {
		String since = LocalDate.now().minusDays(365).toString();
		when(client.getTransactionsSince(eq(DEFAULT_BUDGET), anyString())).thenReturn(List.of(
				tx(LocalDate.now().minusDays(2).toString(), -4250L, "Chipotle Mexican Grill", null, "c1", "Restaurants"),
				tx(LocalDate.now().minusDays(40).toString(), -3150L, "Panera Bread", null, "c1", "Restaurants")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.findLastTransactions("chipotle", null, null);

		assertThat(result).hasSize(1);
		assertThat(result.get(0)).containsEntry("payee_name", "Chipotle Mexican Grill");
	}

	@Test
	@DisplayName("findLastTransactions: memo text is in the search scope")
	void findLastTransactionsMatchesMemo() {
		when(client.getTransactionsSince(eq(DEFAULT_BUDGET), anyString())).thenReturn(List.of(
				tx(LocalDate.now().minusDays(2).toString(), -800L, "Target", "cat food - weekly", "c-pets", "Pets")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.findLastTransactions("cat food", null, null);

		assertThat(result).hasSize(1);
		assertThat((String) result.get(0).get("memo")).contains("cat food");
	}

	@Test
	@DisplayName("findLastTransactions: category_name is in the search scope")
	void findLastTransactionsMatchesCategory() {
		when(client.getTransactionsSince(eq(DEFAULT_BUDGET), anyString())).thenReturn(List.of(
				tx(LocalDate.now().minusDays(1).toString(), -800L, "Generic", null, "c-cat", "Cat Food")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.findLastTransactions("cat food", null, null);

		assertThat(result).hasSize(1);
	}

	@Test
	@DisplayName("findLastTransactions: results sorted descending by date — newest first")
	void findLastTransactionsSortsDescByDate() {
		when(client.getTransactionsSince(eq(DEFAULT_BUDGET), anyString())).thenReturn(List.of(
				tx(LocalDate.now().minusDays(30).toString(), -1000L, "Amazon", null, "c1", "Household"),
				tx(LocalDate.now().minusDays(1).toString(), -2000L, "Amazon", null, "c1", "Household"),
				tx(LocalDate.now().minusDays(10).toString(), -1500L, "Amazon", null, "c1", "Household")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.findLastTransactions("amazon", null, 3);

		List<String> dates = result.stream().map(r -> (String) r.get("date")).toList();
		List<String> sortedDesc = dates.stream().sorted((a, b) -> b.compareTo(a)).toList();
		assertThat(dates).isEqualTo(sortedDesc);
	}

	@Test
	@DisplayName("findLastTransactions: limit parameter caps result set size")
	void findLastTransactionsLimits() {
		List<Map<String, Object>> many = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			many.add(tx(LocalDate.now().minusDays(i).toString(), -100L, "X", null, "c1", "Y"));
		}
		when(client.getTransactionsSince(eq(DEFAULT_BUDGET), anyString())).thenReturn(many);

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.findLastTransactions("x", null, 3);

		assertThat(result).hasSize(3);
	}

	@Test
	@DisplayName("findLastTransactions: widens to 3-year window when 1-year window finds nothing")
	void findLastTransactionsWidensTo3YearsOnNoMatch() {
		String since365 = LocalDate.now().minusDays(365).toString();
		String since3y = LocalDate.now().minusDays(365 * 3).toString();
		when(client.getTransactionsSince(DEFAULT_BUDGET, since365)).thenReturn(List.of());
		when(client.getTransactionsSince(DEFAULT_BUDGET, since3y)).thenReturn(List.of(
				tx(LocalDate.now().minusDays(500).toString(), -800L, "Specialty Pet Store", null, "c-pets", "Pets")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.findLastTransactions("pet store", null, null);

		assertThat(result).hasSize(1);
	}

	@Test
	@DisplayName("findLastTransactions: returns empty list when neither window matches")
	void findLastTransactionsEmptyWhenNoMatchEver() {
		when(client.getTransactionsSince(eq(DEFAULT_BUDGET), anyString())).thenReturn(List.of());

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.findLastTransactions("never happened", null, null);

		assertThat(result).isEmpty();
	}

	@Test
	@DisplayName("findLastTransactions: empty query is rejected with BadInput (would match everything)")
	void findLastTransactionsRejectsEmptyQuery() {
		Map<String, Object> result = (Map<String, Object>) tools.findLastTransactions("", null, null);
		assertThat((Map<String, Object>) result.get("error")).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("findLastTransactions: limit outside 1-50 rejected with BadInput")
	void findLastTransactionsRejectsBadLimit() {
		Map<String, Object> zero = (Map<String, Object>) tools.findLastTransactions("x", null, 0);
		assertThat((Map<String, Object>) zero.get("error")).containsEntry("type", "BadInput");

		Map<String, Object> big = (Map<String, Object>) tools.findLastTransactions("x", null, 51);
		assertThat((Map<String, Object>) big.get("error")).containsEntry("type", "BadInput");
	}

	// ---- spendingSummary ----

	@Test
	@DisplayName("spendingSummary: aggregates by category with per-category and grand totals (outflow-positive)")
	void spendingSummaryGroupsByCategory() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false),
						m("id", "c-rest", "name", "Restaurants", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-15", -4000L, "Aldi", null, "c-groc", "Groceries"),
				tx("2026-02-03", -3000L, "Kroger", null, "c-groc", "Groceries"),
				tx("2026-01-20", -2000L, "Chipotle", null, "c-rest", "Restaurants")));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-02-28", null, null, null, null, null);

		assertThat(result).containsEntry("group_by", "category");
		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		Map<String, Long> totals = new HashMap<>();
		for (Map<String, Object> r : rows) totals.put((String) r.get("key"), (Long) r.get("total_milliunits"));
		assertThat(totals).containsEntry("Groceries", 7000L).containsEntry("Restaurants", 2000L);
		assertThat(result).containsEntry("grand_total_milliunits", 9000L);
		assertThat(result).containsEntry("grand_total", "$9.00");
	}

	@Test
	@DisplayName("spendingSummary: splits ignore parent category; each sub attributed to its own category")
	void spendingSummaryUsesSubtransactionsForSplits() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false),
						m("id", "c-house", "name", "Household", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				splitTx("2026-01-10", -5000L, "Target", List.of(
						sub(-3000L, "Groceries", "c-groc"),
						sub(-2000L, "Household", "c-house")))));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-01-31", null, null, null, null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		Map<String, Long> totals = new HashMap<>();
		for (Map<String, Object> r : rows) totals.put((String) r.get("key"), (Long) r.get("total_milliunits"));
		assertThat(totals).containsEntry("Groceries", 3000L).containsEntry("Household", 2000L);
	}

	@Test
	@DisplayName("spendingSummary: refund nets in category — $200 charge + $50 refund = $150 outflow")
	void spendingSummaryRefundNetsInCategory() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-house", "name", "Household", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-05", -20000L, "Amazon", null, "c-house", "Household"),
				tx("2026-01-10", 5000L, "Amazon", null, "c-house", "Household")));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-01-31", null, null, null, null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0)).containsEntry("key", "Household").containsEntry("total_milliunits", 15000L);
	}

	@Test
	@DisplayName("spendingSummary: 'Inflow: Ready to Assign' routed to inflow_total, not rows")
	void spendingSummaryExcludesIncome() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Internal Master Category", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-inflow", "name", "Inflow: Ready to Assign", "deleted", false, "hidden", false))),
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-05", 500000L, "Employer", null, "c-inflow", "Inflow: Ready to Assign"),
				tx("2026-01-15", -5000L, "Aldi", null, "c-groc", "Groceries")));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-01-31", null, null, null, null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		List<String> keys = rows.stream().map(r -> (String) r.get("key")).toList();
		assertThat(keys).doesNotContain("Inflow: Ready to Assign");
		assertThat(result).containsEntry("inflow_total_milliunits", 500000L).containsEntry("inflow_total", "$500.00");
	}

	@Test
	@DisplayName("spendingSummary: transfers (transfer_account_id set) excluded from rows and inflow_total")
	void spendingSummaryExcludesTransfers() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of());
		Map<String, Object> transfer = tx("2026-01-10", -50000L, "Transfer: Savings", null, null, null);
		transfer.put("transfer_account_id", "a-savings");
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(transfer));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-01-31", null, null, null, null, null);

		assertThat((List<?>) result.get("rows")).isEmpty();
		assertThat(result).containsEntry("inflow_total_milliunits", 0L);
	}

	@Test
	@DisplayName("spendingSummary: group_by='month' pivots to per-month totals for trend analysis")
	void spendingSummaryGroupByMonth() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-10", -40000L, "Aldi", null, "c-groc", "Groceries"),
				tx("2026-02-12", -35000L, "Aldi", null, "c-groc", "Groceries"),
				tx("2026-03-08", -42000L, "Aldi", null, "c-groc", "Groceries")));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-03-31", "month", null, "Groceries", null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		List<String> keys = rows.stream().map(r -> (String) r.get("key")).toList();
		assertThat(keys).containsExactly("2026-01", "2026-02", "2026-03");
		Map<String, Long> totals = new HashMap<>();
		for (Map<String, Object> r : rows) totals.put((String) r.get("key"), (Long) r.get("total_milliunits"));
		assertThat(totals).containsEntry("2026-01", 40000L).containsEntry("2026-02", 35000L).containsEntry("2026-03", 42000L);
	}

	@Test
	@DisplayName("spendingSummary: filter_month shortcut derives start/end as first and last of month")
	void spendingSummaryFilterMonthShortcut() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-03-01")).thenReturn(List.of(
				tx("2026-03-15", -25000L, "Aldi", null, "c-groc", "Groceries")));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary(null, null, null, null, null, null, "2026-03");

		assertThat(result).containsEntry("start_date", "2026-03-01").containsEntry("end_date", "2026-03-31");
	}

	@Test
	@DisplayName("spendingSummary: uncategorized transactions go to (Uncategorized) bucket, not silently dropped")
	void spendingSummaryUncategorizedBucket() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of());
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-10", -1500L, "Mystery", null, null, null)));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-01-31", null, null, null, null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		List<String> keys = rows.stream().map(r -> (String) r.get("key")).toList();
		assertThat(keys).contains("(Uncategorized)");
	}

	@Test
	@DisplayName("spendingSummary: unrecognised group_by rejected with BadInput — no silent default")
	void spendingSummaryBadGroupBy() {
		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-01-31", "weirdly", null, null, null, null);
		assertThat((Map<String, Object>) result.get("error")).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("spendingSummary: payee grouping for splits uses PARENT's payee — parent always wins over sub-level payee")
	void spendingSummaryPayeeGroupingUsesParentPayeeForSplits() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of());
		List<Map<String, Object>> subs = new ArrayList<>();
		Map<String, Object> s1 = sub(-3000L, "Groceries", null);
		s1.put("payee_name", "DIFFERENT");
		subs.add(s1);
		Map<String, Object> s2 = sub(-2000L, "Household", null);
		s2.put("payee_name", null);
		subs.add(s2);
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				splitTx("2026-01-10", -5000L, "Target", subs)));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-01-31", "payee", null, null, null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		List<String> keys = rows.stream().map(r -> (String) r.get("key")).toList();
		assertThat(keys).containsExactly("Target");
		assertThat(rows.get(0)).containsEntry("total_milliunits", 5000L);
	}

	@Test
	@DisplayName("spendingSummary: payee grouping — transactions with no payee_name go to (No Payee) bucket")
	void spendingSummaryNoPayeeBucket() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of());
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-10", -1500L, null, null, null, null)));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-01-01", "2026-01-31", "payee", null, null, null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		List<String> keys = rows.stream().map(r -> (String) r.get("key")).toList();
		assertThat(keys).containsExactly("(No Payee)");
	}

	@Test
	@DisplayName("spendingSummary: null category_name + filter_category — non-split tx excluded gracefully (no NPE)")
	void spendingSummaryFilterCategoryNullCategoryNameNoNpe() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-02-01")).thenReturn(List.of(
				tx("2026-02-05", -1500L, "Mystery", null, null, null)));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-02-01", "2026-02-28", "category", null, "Groceries", null, null);

		assertThat((List<?>) result.get("rows")).isEmpty();
	}

	@Test
	@DisplayName("spendingSummary: split with null-category sub + filter_category — null sub skipped (no NPE)")
	void spendingSummaryFilterCategorySplitSubWithNullCategoryNoNpe() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false)))));
		Map<String, Object> orphan = sub(-5000L, null, null);
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-02-01")).thenReturn(List.of(
				splitTx("2026-02-10", -25000L, "Costco", List.of(
						sub(-20000L, "Groceries", "c-groc"),
						orphan))));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-02-01", "2026-02-28", "category", null, "Groceries", null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		Map<String, Long> totals = new HashMap<>();
		for (Map<String, Object> r : rows) totals.put((String) r.get("key"), (Long) r.get("total_milliunits"));
		assertThat(totals).containsExactly(Map.entry("Groceries", 20000L));
	}

	@Test
	@DisplayName("spendingSummary: filter_category for splits — matching subs contribute (Costco-style split regression)")
	void spendingSummaryFilterCategoryIncludesMatchingSplitSubs() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false),
						m("id", "c-house", "name", "Household", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-02-01")).thenReturn(List.of(
				tx("2026-02-05", -5000L, "Aldi", null, "c-groc", "Groceries"),
				splitTx("2026-02-10", -25000L, "Costco", List.of(
						sub(-20000L, "Groceries", "c-groc"),
						sub(-5000L, "Household", "c-house")))));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-02-01", "2026-02-28", "category", null, "Groceries", null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		Map<String, Long> totals = new HashMap<>();
		Map<String, Integer> counts = new HashMap<>();
		for (Map<String, Object> r : rows) {
			totals.put((String) r.get("key"), (Long) r.get("total_milliunits"));
			counts.put((String) r.get("key"), (Integer) r.get("count"));
		}
		assertThat(totals).containsExactly(Map.entry("Groceries", 25000L));
		assertThat(counts).containsExactly(Map.entry("Groceries", 2));
	}

	@Test
	@DisplayName("spendingSummary: filter_category + group_by=month — split contributes only the sum of matching subs")
	void spendingSummaryFilterCategoryGroupByMonthWithSplits() {
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", "c-groc", "name", "Groceries", "deleted", false, "hidden", false),
						m("id", "c-house", "name", "Household", "deleted", false, "hidden", false)))));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-02-01")).thenReturn(List.of(
				tx("2026-02-05", -5000L, "Aldi", null, "c-groc", "Groceries"),
				splitTx("2026-02-10", -25000L, "Costco", List.of(
						sub(-20000L, "Groceries", "c-groc"),
						sub(-5000L, "Household", "c-house")))));

		Map<String, Object> result = (Map<String, Object>) tools.spendingSummary("2026-02-01", "2026-02-28", "month", null, "Groceries", null, null);

		List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0)).containsEntry("key", "2026-02")
				.containsEntry("total", "$25.00")
				.containsEntry("total_milliunits", 25000L)
				.containsEntry("count", 2);
	}

	// ---- getMonthBudget ----

	@Test
	@DisplayName("getMonthBudget: formats monetary fields, preserves age_of_money, annotates overdrawn flag")
	void getMonthBudgetReturnsFormattedView() {
		when(client.getMonth(DEFAULT_BUDGET, "2026-03-01")).thenReturn(m(
				"month", "2026-03-01",
				"income", 500000,
				"budgeted", 480000,
				"activity", -420000,
				"to_be_budgeted", 20000,
				"age_of_money", 45,
				"categories", List.of(
						m("category_group_name", "Everyday", "name", "Groceries", "deleted", false, "hidden", false,
								"budgeted", 60000, "activity", -55000, "balance", 5000),
						m("category_group_name", "Everyday", "name", "Restaurants", "deleted", false, "hidden", false,
								"budgeted", 20000, "activity", -25000, "balance", -5000))));

		Map<String, Object> result = (Map<String, Object>) tools.getMonthBudget("2026-03", null);

		assertThat(result).containsEntry("month", "2026-03-01");
		assertThat(result).containsEntry("income", "$500.00");
		assertThat(result).containsEntry("budgeted", "$480.00");
		assertThat(result).containsEntry("activity", "-$420.00");
		assertThat(result).containsEntry("to_be_budgeted", "$20.00");
		assertThat(result).containsEntry("age_of_money", 45);
		List<Map<String, Object>> cats = (List<Map<String, Object>>) result.get("categories");
		assertThat(cats).hasSize(2);
		assertThat(cats.get(1)).containsEntry("overdrawn", true);
	}

	@Test
	@DisplayName("getMonthBudget: 'current' sentinel forwarded to YNAB API — callers needn't know today's date")
	void getMonthBudgetAcceptsCurrent() {
		Map<String, Object> monthPayload = m(
				"month", "2026-04-01",
				"income", 0, "budgeted", 0, "activity", 0, "to_be_budgeted", 0,
				"categories", List.of());
		monthPayload.put("age_of_money", null);
		when(client.getMonth(DEFAULT_BUDGET, "current")).thenReturn(monthPayload);

		Map<String, Object> result = (Map<String, Object>) tools.getMonthBudget("current", null);

		assertThat(result).containsEntry("month", "2026-04-01");
	}

	@Test
	@DisplayName("getMonthBudget: free-text month rejected with BadInput before API call")
	void getMonthBudgetInvalidFormat() {
		Map<String, Object> result = (Map<String, Object>) tools.getMonthBudget("March 2026", null);
		assertThat((Map<String, Object>) result.get("error")).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("getMonthBudget: YNAB NotFound becomes NotFound in the tool response")
	void getMonthBudgetNotFound() {
		when(client.getMonth(DEFAULT_BUDGET, "1990-01-01")).thenThrow(new YnabError.NotFoundError("no month"));

		Map<String, Object> result = (Map<String, Object>) tools.getMonthBudget("1990-01", null);

		assertThat((Map<String, Object>) result.get("error")).containsEntry("type", "NotFound");
	}

	@Test
	@DisplayName("getMonthBudget: deleted and hidden categories are stripped from the view")
	void getMonthBudgetSkipsDeletedAndHiddenCategories() {
		when(client.getMonth(DEFAULT_BUDGET, "2026-03-01")).thenReturn(m(
				"month", "2026-03-01",
				"income", 0, "budgeted", 0, "activity", 0, "to_be_budgeted", 0, "age_of_money", null,
				"categories", List.of(
						m("category_group_name", "G", "name", "Kept", "deleted", false, "hidden", false, "budgeted", 1000, "activity", 0, "balance", 1000),
						m("category_group_name", "G", "name", "Deleted", "deleted", true, "hidden", false, "budgeted", 1000, "activity", 0, "balance", 1000),
						m("category_group_name", "G", "name", "Hidden", "deleted", false, "hidden", true, "budgeted", 1000, "activity", 0, "balance", 1000))));

		Map<String, Object> result = (Map<String, Object>) tools.getMonthBudget("2026-03", null);

		List<Map<String, Object>> cats = (List<Map<String, Object>>) result.get("categories");
		assertThat(cats).extracting(c -> c.get("name")).containsExactly("Kept");
	}

	@Test
	@DisplayName("getMonthBudget: Internal Master Category filtered out but Credit Card Payments preserved")
	void getMonthBudgetSkipsInternalMasterCategoryButKeepsCreditCardPayments() {
		when(client.getMonth(DEFAULT_BUDGET, "2026-03-01")).thenReturn(m(
				"month", "2026-03-01",
				"income", 0, "budgeted", 0, "activity", 0, "to_be_budgeted", 0, "age_of_money", null,
				"categories", List.of(
						m("category_group_name", "Everyday", "name", "Groceries", "deleted", false, "hidden", false, "budgeted", 1000, "activity", 0, "balance", 1000),
						m("category_group_name", "Internal Master Category", "name", "Deferred Income SubCategory", "deleted", false, "hidden", false, "budgeted", 0, "activity", 0, "balance", 0),
						m("category_group_name", "Credit Card Payments", "name", "Visa", "deleted", false, "hidden", false, "budgeted", 500, "activity", -500, "balance", 0))));

		Map<String, Object> result = (Map<String, Object>) tools.getMonthBudget("2026-03", null);

		List<Map<String, Object>> cats = (List<Map<String, Object>>) result.get("categories");
		List<String> names = cats.stream().map(c -> (String) c.get("name")).toList();
		assertThat(names).contains("Groceries").contains("Visa").doesNotContain("Deferred Income SubCategory");
	}

	// ---- searchTransactions ----

	@Test
	@DisplayName("searchTransactions: no account/category filter hits full-budget endpoint")
	void searchTransactionsFullEndpointNoFilters() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-15", -4250L, "Chipotle", null, "c1", "Restaurants")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.searchTransactions(null, null, "2026-01-01", "2026-01-31", null, null, null, null, null);

		assertThat(result).hasSize(1);
		assertThat(result.get(0)).containsEntry("payee_name", "Chipotle");
	}

	@Test
	@DisplayName("searchTransactions: account filter routes to per-account endpoint (not full-budget)")
	void searchTransactionsRoutesByAccount() {
		String creditUuid = "11111111-1111-1111-1111-111111111111";
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				m("id", creditUuid, "name", "Credit", "closed", false, "deleted", false)));
		when(client.getAccountTransactions(DEFAULT_BUDGET, creditUuid, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-15", -4250L, "Chipotle", null, "c1", "Restaurants")));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-01", -1L, "SHOULD NOT APPEAR", null, null, null)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.searchTransactions(null, null, "2026-01-01", "2026-01-31", "Credit", null, null, null, null);

		List<String> payees = result.stream().map(r -> (String) r.get("payee_name")).toList();
		assertThat(payees).contains("Chipotle").doesNotContain("SHOULD NOT APPEAR");
	}

	@Test
	@DisplayName("searchTransactions: category filter (no account) routes to per-category endpoint for efficiency")
	void searchTransactionsRoutesByCategoryWhenNoAccount() {
		String grocUuid = "22222222-2222-2222-2222-222222222222";
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				m("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						m("id", grocUuid, "name", "Groceries", "deleted", false, "hidden", false)))));
		when(client.getCategoryTransactions(DEFAULT_BUDGET, grocUuid, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-05", -5000L, "Aldi", null, grocUuid, "Groceries")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.searchTransactions(null, null, "2026-01-01", "2026-01-31", null, "Groceries", null, null, null);

		assertThat(result).hasSize(1);
	}

	@Test
	@DisplayName("searchTransactions: query filters by case-insensitive payee/memo substring")
	void searchTransactionsQueryFiltersPayeeOrMemo() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-05", -100L, "Aldi", null, "c1", "Groceries"),
				tx("2026-01-07", -200L, "Amazon", "usb cable", "c2", "Household")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.searchTransactions(null, "amazon", "2026-01-01", "2026-01-31", null, null, null, null, null);

		List<String> payees = result.stream().map(r -> (String) r.get("payee_name")).toList();
		assertThat(payees).containsExactly("Amazon");
	}

	@Test
	@DisplayName("searchTransactions: min/max filter by absolute magnitude (sign-independent)")
	void searchTransactionsMinMaxAmountMagnitude() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-05", -12000L, "A", null, "c1", "X"),
				tx("2026-01-06", -150000L, "B", null, "c1", "X"),
				tx("2026-01-07", -5000L, "C", null, "c1", "X")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.searchTransactions(null, null, "2026-01-01", "2026-01-31", null, null, 10.0, 100.0, null);

		List<String> payees = result.stream().map(r -> (String) r.get("payee_name")).toList();
		assertThat(payees).containsExactly("A");
	}

	@Test
	@DisplayName("searchTransactions: end_date filtered client-side — YNAB API takes since_date only")
	void searchTransactionsEndDateClientFiltered() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-05", -1000L, "In range", null, "c1", "X"),
				tx("2026-03-20", -1000L, "Out of range", null, "c1", "X")));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.searchTransactions(null, null, "2026-01-01", "2026-02-28", null, null, null, null, null);

		List<String> payees = result.stream().map(r -> (String) r.get("payee_name")).toList();
		assertThat(payees).containsExactly("In range");
	}

	@Test
	@DisplayName("searchTransactions: limit caps result count to prevent context-window flooding")
	void searchTransactionsLimit() {
		List<Map<String, Object>> many = new ArrayList<>();
		for (int i = 1; i <= 10; i++) {
			String day = i < 10 ? "0" + i : Integer.toString(i);
			many.add(tx("2026-01-" + day, -100L, "X", null, "c1", "Y"));
		}
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(many);

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.searchTransactions(null, null, "2026-01-01", "2026-01-31", null, null, null, null, 3);

		assertThat(result).hasSize(3);
	}

	@Test
	@DisplayName("searchTransactions: limit >200 rejected with BadInput")
	void searchTransactionsRejectsBadLimit() {
		Map<String, Object> result = (Map<String, Object>) tools.searchTransactions(null, null, "2026-01-01", "2026-01-31", null, null, null, null, 201);
		assertThat((Map<String, Object>) result.get("error")).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("searchTransactions: unresolvable account returns BadInput with field=account for LLM self-correction")
	void searchTransactionsUnresolvableAccount() {
		String checkingUuid = "33333333-3333-3333-3333-333333333333";
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				m("id", checkingUuid, "name", "Checking", "closed", false, "deleted", false)));

		Map<String, Object> result = (Map<String, Object>) tools.searchTransactions(null, null, "2026-01-01", "2026-01-31", "Nonexistent", null, null, null, null);

		Map<String, Object> err = (Map<String, Object>) result.get("error");
		assertThat(err).containsEntry("type", "BadInput").containsEntry("field", "account");
	}
}
