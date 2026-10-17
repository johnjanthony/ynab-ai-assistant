package com.johnanthony.ynab.payments;

import com.johnanthony.ynab.client.YnabModels.Account;
import com.johnanthony.ynab.client.YnabModels.ScheduledTransaction;
import com.johnanthony.ynab.client.YnabModels.Transaction;
import com.johnanthony.ynab.payments.CardDecision.Create;
import com.johnanthony.ynab.payments.CardDecision.Delete;
import com.johnanthony.ynab.payments.CardDecision.Ignore;
import com.johnanthony.ynab.payments.CardDecision.Leave;
import com.johnanthony.ynab.payments.CardDecision.Problem;
import com.johnanthony.ynab.payments.CardDecision.Update;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentPlannerTest {

	private static final LocalDate TODAY = d("2026-10-17");
	private static final String TERMS = "statement: closes 16, due 11";
	private static final LocalDate CLOSE = d("2026-10-16");

	private final PaymentPlanner planner = new PaymentPlanner();

	private static LocalDate d(String iso) {
		return LocalDate.parse(iso);
	}

	private static Account card(String note, boolean linked, boolean inError, long clearedBalance) {
		return new Account("card-1", "Test Card", "creditCard", true, false, false, clearedBalance, clearedBalance, 0L, note, "payee-card", linked, inError);
	}

	private static Account card(long clearedBalance) {
		return card(TERMS, true, false, clearedBalance);
	}

	private static Transaction posted(String date, long amount, String cleared, String transferAccountId) {
		return new Transaction("t-" + date + amount, date, amount, null, cleared, true, "card-1", "Test Card", null, null, null, null, transferAccountId, false, List.of());
	}

	private static ScheduledTransaction scheduled(String id, String accountId, String date, long amount, String memo, String transferAccountId) {
		return new ScheduledTransaction(id, date, date, "never", amount, memo, accountId, null, null, null, null, null, transferAccountId, false, List.of());
	}

	private static ScheduledTransaction ownEntry(String id, long amount, long memoAmount, LocalDate memoClose) {
		return ownEntry(id, amount, memoAmount, memoClose, "2026-11-11");
	}

	private static ScheduledTransaction ownEntry(String id, long amount, long memoAmount, LocalDate memoClose, String date) {
		return scheduled(id, "card-1", date, amount, PaymentMemo.format(memoClose, memoAmount), "chk-1");
	}

	private CardDecision plan(Account card, List<Transaction> txns, List<ScheduledTransaction> scheduled) {
		return planner.plan(card, TODAY, txns, scheduled);
	}

	@Test
	@DisplayName("an account that is not an open credit card is ignored")
	void ignoresAccountsThatAreNotOpenCreditCards() {
		Account checking = new Account("chk-1", "Test Checking", "checking", true, false, false, 0L, 0L, 0L, TERMS, "payee-chk", true, false);
		Account closedCard = new Account("card-1", "Test Card", "creditCard", true, true, false, -5_000L, -5_000L, 0L, TERMS, "payee-card", true, false);

		assertThat(plan(checking, List.of(), List.of())).isInstanceOf(Ignore.class);
		assertThat(plan(closedCard, List.of(), List.of())).isInstanceOf(Ignore.class);
	}

	@Test
	@DisplayName("an unlinked card is ignored even when its note has a statement line")
	void ignoresUnlinkedCardEvenWithStatementLine() {
		assertThat(plan(card(TERMS, false, false, -100_000), List.of(), List.of())).isInstanceOf(Ignore.class);
	}

	@Test
	@DisplayName("a card without a statement line has opted out and is ignored")
	void ignoresCardWithoutStatementLine() {
		assertThat(plan(card("moved from another bank", true, false, -100_000), List.of(), List.of())).isInstanceOf(Ignore.class);
	}

	@Test
	@DisplayName("a malformed statement line is a problem naming the card")
	void malformedStatementLineIsAProblem() {
		assertThat(plan(card("statement: closes 40, due 11", true, false, -100_000), List.of(), List.of()))
				.isInstanceOfSatisfying(Problem.class, p -> assertThat(p.message()).contains("Test Card"));
	}

	@Test
	@DisplayName("a linked card whose bank connection is in error is a problem: its cleared data may be stale")
	void brokenBankConnectionIsAProblem() {
		assertThat(plan(card(TERMS, true, true, -100_000), List.of(), List.of()))
				.isInstanceOfSatisfying(Problem.class, p -> assertThat(p.message()).contains("bank connection"));
	}

	@Test
	@DisplayName("the payment is the cleared balance as of the close: cleared after the close and uncleared are left out")
	void createsPaymentForClearedBalanceAsOfClose() {
		List<Transaction> txns = List.of(
				posted("2026-10-17", -165_440, "cleared", null),
				posted("2026-10-10", -5_000, "reconciled", null),
				posted("2026-10-17", -50_000, "uncleared", null));

		assertThat(plan(card(-1_400_000), txns, List.of())).isInstanceOfSatisfying(Create.class, c -> {
			assertThat(c.amount()).isEqualTo(1_234_560L);
			assertThat(c.cycle().close()).isEqualTo(CLOSE);
			assertThat(c.cycle().due()).isEqualTo(d("2026-11-11"));
		});
	}

	@Test
	@DisplayName("a payment John scheduled by hand on the card leaves the card alone")
	void leavesCardWhenPaymentAlreadyScheduledByHand() {
		List<ScheduledTransaction> scheduled = List.of(scheduled("st-hand", "card-1", "2026-11-11", 1_750_000, null, "chk-1"));

		assertThat(plan(card(-1_400_000), List.of(), scheduled)).isEqualTo(new Leave("payment already recorded"));
	}

	@Test
	@DisplayName("a transfer John scheduled from the funding side leaves the card alone")
	void leavesCardWhenTransferScheduledFromFundingSide() {
		List<ScheduledTransaction> scheduled = List.of(scheduled("st-hand", "chk-1", "2026-11-11", -500_000, null, "card-1"));

		assertThat(plan(card(-1_400_000), List.of(), scheduled)).isEqualTo(new Leave("payment already recorded"));
	}

	@Test
	@DisplayName("the scheduler's own unedited entry follows a changed estimate")
	void updatesOwnEntryWhenEstimateChanges() {
		List<ScheduledTransaction> scheduled = List.of(ownEntry("st-1", 1_100_000, 1_100_000, CLOSE));

		assertThat(plan(card(-1_234_560), List.of(), scheduled)).isInstanceOfSatisfying(Update.class, u -> {
			assertThat(u.scheduledTransactionId()).isEqualTo("st-1");
			assertThat(u.amount()).isEqualTo(1_234_560L);
			assertThat(u.cycle().close()).isEqualTo(CLOSE);
		});
	}

	@Test
	@DisplayName("an own entry already at the estimate is left as it is")
	void leavesOwnEntryThatIsUpToDate() {
		List<ScheduledTransaction> scheduled = List.of(ownEntry("st-1", 1_234_560, 1_234_560, CLOSE));

		assertThat(plan(card(-1_234_560), List.of(), scheduled)).isEqualTo(new Leave("up to date"));
	}

	@Test
	@DisplayName("an own entry whose amount John changed is never touched again")
	void leavesOwnEntryEditedByHand() {
		List<ScheduledTransaction> scheduled = List.of(ownEntry("st-1", 1_500_000, 1_400_000, CLOSE));

		assertThat(plan(card(-1_234_560), List.of(), scheduled)).isEqualTo(new Leave("edited by hand"));
	}

	@Test
	@DisplayName("an own entry whose date John moved is never touched again, even with its amount unchanged")
	void ownEntryWithMovedDateIsLeftAlone() {
		List<ScheduledTransaction> scheduled = List.of(ownEntry("st-1", 1_100_000, 1_100_000, CLOSE, "2026-11-13"));

		assertThat(plan(card(-1_234_560), List.of(), scheduled)).isEqualTo(new Leave("edited by hand"));
	}

	@Test
	@DisplayName("an own entry John set to $0 to stop the cycle is left alone, not replaced")
	void zeroedOwnEntryIsLeftAlone() {
		List<ScheduledTransaction> scheduled = List.of(ownEntry("st-1", 0, 1_100_000, CLOSE));

		assertThat(plan(card(-1_234_560), List.of(), scheduled)).isEqualTo(new Leave("edited by hand"));
	}

	@Test
	@DisplayName("an own entry is deleted once nothing is owed")
	void deletesOwnEntryWhenNothingOwed() {
		List<ScheduledTransaction> scheduled = List.of(ownEntry("st-1", 1_100_000, 1_100_000, CLOSE));

		assertThat(plan(card(0), List.of(), scheduled)).isEqualTo(new Delete("st-1"));
	}

	@Test
	@DisplayName("an own entry plus one John entered is a likely duplicate: a problem, nothing changed")
	void ownEntryPlusHandEntryIsAProblem() {
		List<ScheduledTransaction> scheduled = List.of(
				ownEntry("st-1", 1_100_000, 1_100_000, CLOSE),
				scheduled("st-hand", "card-1", "2026-11-10", 1_100_000, null, "chk-1"));

		assertThat(plan(card(-1_234_560), List.of(), scheduled))
				.isInstanceOfSatisfying(Problem.class, p -> assertThat(p.message()).contains("Test Card"));
	}

	@Test
	@DisplayName("two own entries for one cycle (a create whose response was lost) are a problem, not a silent pick")
	void twoOwnEntriesForSameCycleIsAProblem() {
		List<ScheduledTransaction> scheduled = List.of(
				ownEntry("st-1", 1_100_000, 1_100_000, CLOSE),
				ownEntry("st-2", 1_100_000, 1_100_000, CLOSE));

		assertThat(plan(card(-1_234_560), List.of(), scheduled))
				.isInstanceOfSatisfying(Problem.class, p -> assertThat(p.message()).contains("Test Card"));
	}

	@Test
	@DisplayName("an own entry naming the previous close, dated the previous due date, is not this cycle's entry")
	void ownEntryFromPreviousCycleIsNotThisCyclesEntry() {
		List<ScheduledTransaction> scheduled = List.of(ownEntry("st-old", 900_000, 900_000, d("2026-09-16"), "2026-10-11"));

		assertThat(plan(card(-1_234_560), List.of(), scheduled)).isInstanceOf(Create.class);
	}

	@Test
	@DisplayName("after the note's closing day changes, the entry dated this cycle's due date is still the scheduler's own, not a reason to create a second")
	void ownEntryStaysOwnAfterClosingDayChange() {
		// Created while the note said "closes 15": its memo names Oct 15, but it pays the statement due Nov 11.
		List<ScheduledTransaction> scheduled = List.of(ownEntry("st-1", 1_100_000, 1_100_000, d("2026-10-15")));

		assertThat(plan(card(-1_234_560), List.of(), scheduled)).isInstanceOfSatisfying(Update.class, u -> {
			assertThat(u.scheduledTransactionId()).isEqualTo("st-1");
			assertThat(u.cycle().close()).isEqualTo(CLOSE);
		});
	}

	@Test
	@DisplayName("the scheduler's entry already entered in the register (Enter Now) counts as recorded, not as missing")
	void ownEntryEnteredInRegisterCountsAsRecorded() {
		Transaction entered = new Transaction("t-1", "2026-10-17", 1_100_000L, PaymentMemo.format(CLOSE, 1_100_000), "uncleared", true,
				"card-1", "Test Card", null, null, null, null, "chk-1", false, List.of());

		assertThat(plan(card(-1_234_560), List.of(entered), List.of())).isEqualTo(new Leave("payment already recorded"));
	}

	@Test
	@DisplayName("a previous payment that posted after this close still belongs to the previous cycle")
	void latePostedPreviousPaymentDoesNotCountForThisCycle() {
		Account card = card("statement: closes 31, due 28", true, false, -200_000);
		List<Transaction> txns = List.of(posted("2027-03-01", 300_000, "cleared", "chk-1"));

		assertThat(planner.plan(card, d("2027-03-05"), txns, List.of()))
				.isInstanceOfSatisfying(Create.class, c -> assertThat(c.amount()).isEqualTo(500_000L));
	}

	@Test
	@DisplayName("on the due date nothing is written: YNAB has already converted the entry")
	void noDecisionOnDueDate() {
		assertThat(planner.plan(card(-1_234_560), d("2026-11-11"), List.of(), List.of())).isInstanceOf(Leave.class);
	}

	@Test
	@DisplayName("a card in credit owes nothing and gets no entry")
	void creditBalanceCreatesNothing() {
		assertThat(plan(card(25_000), List.of(), List.of())).isEqualTo(new Leave("nothing owed"));
	}
}
