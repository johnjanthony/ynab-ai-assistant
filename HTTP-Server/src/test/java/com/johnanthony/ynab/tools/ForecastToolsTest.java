package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabModels.Account;
import com.johnanthony.ynab.client.YnabModels.ScheduledTransaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ForecastToolsTest {

	private static final String DEFAULT_BUDGET = "default-budget";

	private YnabClient client;
	private ForecastTools tools;

	@BeforeEach
	void setUp() {
		client = mock(YnabClient.class);
		tools = new ForecastTools(new ToolUtils(client, DEFAULT_BUDGET));
	}

	private static ScheduledTransaction scheduled(String id, String dateNext, String frequency, long amount,
	                                              String accountId, String accountName, String payeeName, String transferAccountId) {
		return new ScheduledTransaction(id, dateNext, dateNext, frequency, amount, null,
				accountId, accountName, null, payeeName, null, null,
				transferAccountId, false, List.of());
	}

	private static ScheduledTransaction withDeletedTrue(ScheduledTransaction s) {
		return new ScheduledTransaction(s.id(), s.dateFirst(), s.dateNext(), s.frequency(), s.amount(), s.memo(),
				s.accountId(), s.accountName(), s.payeeId(), s.payeeName(), s.categoryId(), s.categoryName(),
				s.transferAccountId(), true, s.subtransactions());
	}

	private static ScheduledTransaction withMemoAndCategory(ScheduledTransaction s, String memo, String categoryName) {
		return new ScheduledTransaction(s.id(), s.dateFirst(), s.dateNext(), s.frequency(), s.amount(), memo,
				s.accountId(), s.accountName(), s.payeeId(), s.payeeName(), s.categoryId(), categoryName,
				s.transferAccountId(), s.deleted(), s.subtransactions());
	}

	private static Account account(String id, String name, String type, boolean onBudget, boolean closed, long balance) {
		return new Account(id, name, type, onBudget, closed, false, balance, null, null, null, null, null, null);
	}

	// --- listScheduledTransactions ---

	@Test
	@DisplayName("listScheduledTransactions: weekly expands into individual occurrences within days_ahead, each with date/amount/frequency")
	void weeklyExpands() {
		LocalDate today = LocalDate.now();
		String dateNext = today.plusDays(1).toString();
		ScheduledTransaction s = withMemoAndCategory(
				scheduled("s1", dateNext, "weekly", -2500L, "a1", "Credit", "Starbucks", null),
				"Coffee", "Dining");
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of(s));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listScheduledTransactions(null, 21);

		assertThat(result).hasSize(3);
		assertThat(result.get(0)).containsEntry("occurs_on", dateNext);
		assertThat(result.get(0)).containsEntry("amount", "-$2.50");
		assertThat(result.get(0)).containsEntry("amount_milliunits", -2500L);
		assertThat(result.get(0)).containsEntry("frequency", "weekly");
	}

	@Test
	@DisplayName("listScheduledTransactions: deleted scheduled entries are omitted from the forecast")
	void skipsDeleted() {
		LocalDate today = LocalDate.now();
		String future = today.plusDays(5).toString();
		ScheduledTransaction kept = scheduled("s1", future, "never", -100L, "a1", "A", "Kept", null);
		ScheduledTransaction dropped = withDeletedTrue(scheduled("s2", future, "never", -100L, "a1", "A", "Dropped", null));
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of(kept, dropped));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listScheduledTransactions(null, 30);

		assertThat(result).extracting(r -> r.get("payee_name")).containsExactly("Kept");
	}

	@Test
	@DisplayName("listScheduledTransactions: results sorted ascending by date — most imminent first, regardless of API order")
	void sortedAscending() {
		LocalDate today = LocalDate.now();
		String a = today.plusDays(3).toString();
		String b = today.plusDays(10).toString();
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of(
				scheduled("s-later", b, "never", -100L, "a1", "A", "Later", null),
				scheduled("s-earlier", a, "never", -100L, "a1", "A", "Earlier", null)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listScheduledTransactions(null, 30);

		assertThat(result).extracting(r -> r.get("payee_name")).containsExactly("Earlier", "Later");
	}

	@Test
	@DisplayName("listScheduledTransactions: days_ahead outside 1-365 rejected with BadInput — 0 meaningless, >year useless")
	void rejectsBadDaysAhead() {
		Map<String, Object> zero = (Map<String, Object>) tools.listScheduledTransactions(null, 0);
		assertThat((Map<String, Object>) zero.get("error")).containsEntry("type", "BadInput");

		Map<String, Object> big = (Map<String, Object>) tools.listScheduledTransactions(null, 366);
		assertThat((Map<String, Object>) big.get("error")).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("listScheduledTransactions: date_next already in the past is excluded — overdue items, not forecast items")
	void skipsPastDateNext() {
		LocalDate today = LocalDate.now();
		String past = today.minusDays(10).toString();
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of(
				scheduled("s1", past, "never", -100L, "a1", "A", "Old", null)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.listScheduledTransactions(null, 30);

		assertThat(result).isEmpty();
	}

	// --- projectAccountBalance ---

	@Test
	@DisplayName("projectAccountBalance: single account — reports starting/ending/min balance, min date, below_zero flag, count")
	void projectBalanceSingleAccount() {
		LocalDate today = LocalDate.now();
		String future = today.plusDays(10).toString();
		String through = today.plusDays(30).toString();
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				account("a-check", "Checking", "checking", true, false, 100_000L)));
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of(
				scheduled("s1", future, "never", -25_000L, "a-check", "Checking", "Landlord", null)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.projectAccountBalance(through, null, "Checking");

		assertThat(result).hasSize(1);
		Map<String, Object> row = result.get(0);
		assertThat(row).containsEntry("account_name", "Checking");
		assertThat(row).containsEntry("starting_balance_milliunits", 100_000L);
		assertThat(row).containsEntry("ending_balance_milliunits", 75_000L);
		assertThat(row).containsEntry("min_balance_milliunits", 75_000L);
		assertThat(row).containsEntry("min_balance_date", future);
		assertThat(row).containsEntry("below_zero", false);
		assertThat(row).containsEntry("applied_transaction_count", 1);
	}

	@Test
	@DisplayName("projectAccountBalance: flags below_zero + first date when balance temporarily goes negative before income recovers")
	void flagsBelowZero() {
		LocalDate today = LocalDate.now();
		String d1 = today.plusDays(5).toString();
		String d2 = today.plusDays(20).toString();
		String through = today.plusDays(30).toString();
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				account("a-check", "Checking", "checking", true, false, 10_000L)));
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of(
				scheduled("s1", d1, "never", -15_000L, "a-check", "Checking", "Bill A", null),
				scheduled("s2", d2, "never", 20_000L, "a-check", "Checking", "Paycheck", null)));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.projectAccountBalance(through, null, "Checking");

		Map<String, Object> row = result.get(0);
		assertThat(row).containsEntry("below_zero", true);
		assertThat(row).containsEntry("below_zero_first_date", d1);
		assertThat(row).containsEntry("min_balance_milliunits", -5_000L);
		assertThat(row).containsEntry("ending_balance_milliunits", 15_000L);
	}

	@Test
	@DisplayName("projectAccountBalance: no account filter projects all open on-budget accounts (closed and off-budget excluded)")
	void allAccountsWhenNone() {
		LocalDate today = LocalDate.now();
		String through = today.plusDays(30).toString();
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				account("a-check", "Checking", "checking", true, false, 100_000L),
				account("a-save", "Savings", "savings", true, false, 500_000L),
				account("a-closed", "Old", "checking", true, true, 0L),
				account("a-offbudget", "Brokerage", "otherAsset", false, false, 1_000_000L)));
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of());

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.projectAccountBalance(through, null, null);

		assertThat(result).extracting(r -> r.get("account_name")).containsExactlyInAnyOrder("Checking", "Savings");
	}

	@Test
	@DisplayName("projectAccountBalance: transfer applies opposite side — source debited, destination credited")
	void transferAppliesOppositeSide() {
		LocalDate today = LocalDate.now();
		String d1 = today.plusDays(5).toString();
		String through = today.plusDays(30).toString();
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				account("a-check", "Checking", "checking", true, false, 100_000L),
				account("a-save", "Savings", "savings", true, false, 200_000L)));
		ScheduledTransaction transfer = withMemoAndCategory(
				scheduled("s1", d1, "never", -30_000L, "a-check", "Checking", "Transfer : Savings", "a-save"),
				"transfer", null);
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of(transfer));

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.projectAccountBalance(through, null, null);

		Map<String, Long> byName = new HashMap<>();
		for (Map<String, Object> r : result) {
			byName.put((String) r.get("account_name"), (Long) r.get("ending_balance_milliunits"));
		}
		assertThat(byName).containsEntry("Checking", 70_000L);
		assertThat(byName).containsEntry("Savings", 230_000L);
	}

	@Test
	@DisplayName("projectAccountBalance: invalid through_date is rejected with BadInput before any API calls")
	void rejectsBadThroughDate() {
		Map<String, Object> result = (Map<String, Object>) tools.projectAccountBalance("next month", null, null);
		assertThat((Map<String, Object>) result.get("error")).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("projectAccountBalance: credit card (debt type) with negative balance NOT flagged below_zero — that's normal owing")
	void creditCardNotFlaggedBelowZero() {
		LocalDate today = LocalDate.now();
		String through = today.plusDays(30).toString();
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				account("a-cc", "Credit Card", "creditCard", true, false, -50_000L),
				account("a-check", "Checking", "checking", true, false, 10_000L)));
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of());

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.projectAccountBalance(through, null, null);

		Map<String, Map<String, Object>> byName = new HashMap<>();
		for (Map<String, Object> r : result) byName.put((String) r.get("account_name"), r);
		assertThat(byName.get("Credit Card")).containsEntry("below_zero", false);
		assertThat(byName.get("Credit Card")).containsEntry("below_zero_first_date", null);
		assertThat(byName.get("Credit Card")).containsEntry("min_balance_milliunits", -50_000L);
		assertThat(byName.get("Checking")).containsEntry("below_zero", false);
	}

	@Test
	@DisplayName("projectAccountBalance: mortgage (loan type) with naturally negative balance also not flagged below_zero")
	void mortgageNotFlaggedBelowZero() {
		LocalDate today = LocalDate.now();
		String through = today.plusDays(30).toString();
		when(client.getAccounts(DEFAULT_BUDGET)).thenReturn(List.of(
				account("a-mort", "Mortgage", "mortgage", true, false, -350_000_000L)));
		when(client.getScheduledTransactions(DEFAULT_BUDGET)).thenReturn(List.of());

		List<Map<String, Object>> result = (List<Map<String, Object>>) tools.projectAccountBalance(through, null, null);

		Map<String, Object> row = result.get(0);
		assertThat(row).containsEntry("below_zero", false);
		assertThat(row).containsEntry("below_zero_first_date", null);
	}
}
