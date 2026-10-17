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

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static java.lang.Boolean.TRUE;

/**
 * Decides, for one card on one day, whether its statement payment needs creating, updating, deleting
 * or leaving alone. Pure: YNAB data in, a {@link CardDecision} out, so every rule is unit-testable
 * without HTTP.
 *
 * <p>The estimate is the card's cleared balance as of the close date: the current cleared balance
 * minus whatever cleared after the close, which the bank puts on the next statement.
 *
 * <p>Only entries carrying the scheduler's memo for this cycle are ever changed, and only while their
 * amount still equals the amount in that memo and their date is still the due date. Any other transfer
 * into the card is John's payment, attributed to the cycle whose due date is nearest its date.
 */
public final class PaymentPlanner {

	private static final String CREDIT_CARD = "creditCard";

	public CardDecision plan(Account card, LocalDate today, List<Transaction> cardTransactions, List<ScheduledTransaction> allScheduled) {
		if (!CREDIT_CARD.equals(card.type()) || TRUE.equals(card.closed()) || TRUE.equals(card.deleted())) return new Ignore();
		// An unlinked card's cleared status moves only on a manual file import, so its cleared balance is not trustworthy.
		if (!TRUE.equals(card.directImportLinked())) return new Ignore();

		Optional<StatementTerms> terms;
		try {
			terms = StatementTerms.parse(card.note());
		} catch (IllegalArgumentException e) {
			return new Problem(card.name() + ": statement line is not 'statement: closes N, due N' - " + e.getMessage());
		}
		if (terms.isEmpty()) return new Ignore();

		if (TRUE.equals(card.directImportInError())) {
			return new Problem(card.name() + ": YNAB's bank connection needs attention, so its payment was not recorded or updated");
		}

		StatementCycle cycle = StatementCycle.current(today, terms.get());
		if (!cycle.acceptsWrites(today)) return new Leave("no open statement cycle");

		long owed = owedAtClose(card, cycle, cardTransactions);

		List<ScheduledTransaction> own = new ArrayList<>();
		boolean otherPayment = false;
		for (ScheduledTransaction s : allScheduled) {
			if (TRUE.equals(s.deleted())) continue;
			boolean intoCard = card.id().equals(s.accountId()) && s.amount() > 0 && s.transferAccountId() != null;
			boolean fromFundingSide = card.id().equals(s.transferAccountId()) && s.amount() < 0;
			Optional<PaymentMemo> memo = PaymentMemo.parse(s.memo());
			if (memo.isPresent()) {
				// Whatever its amount now: John stops a cycle by setting the entry to $0, which must read as an edit, not as no entry.
				// Its date counts as well as its memo, so changing the note's closing day does not orphan an existing entry.
				boolean thisCycle = memo.get().close().equals(cycle.close()) || cycle.owns(LocalDate.parse(s.dateNext()));
				if (card.id().equals(s.accountId()) && thisCycle) own.add(s);
			} else if ((intoCard || fromFundingSide) && cycle.owns(LocalDate.parse(s.dateNext()))) {
				otherPayment = true;
			}
		}
		for (Transaction t : cardTransactions) {
			if (TRUE.equals(t.deleted())) continue;
			Optional<PaymentMemo> memo = PaymentMemo.parse(t.memo());
			if (memo.isPresent()) {
				// The scheduler's entry for this cycle, already in the register (Enter Now): recorded, and no longer the scheduler's to change.
				if (memo.get().close().equals(cycle.close())) otherPayment = true;
			} else if (t.amount() > 0 && t.transferAccountId() != null && cycle.owns(LocalDate.parse(t.date()))) {
				otherPayment = true;
			}
		}

		if (own.size() > 1) {
			return new Problem(card.name() + ": " + own.size() + " scheduler entries for the statement that closed " + cycle.close()
					+ ", a likely duplicate. Nothing was changed; delete the extra entry in YNAB.");
		}
		if (own.size() == 1 && otherPayment) {
			return new Problem(card.name() + ": the scheduler's entry and a payment entered by hand both cover the statement that closed "
					+ cycle.close() + ", a likely duplicate. Nothing was changed; delete one of them in YNAB.");
		}
		if (otherPayment) return new Leave("payment already recorded");
		if (own.isEmpty()) return owed > 0 ? new Create(cycle, owed) : new Leave("nothing owed");

		ScheduledTransaction entry = own.getFirst();
		long written = PaymentMemo.parse(entry.memo()).orElseThrow().amountMilliunits();
		// An update rewrites the whole entry, so a moved date is an edit too, not just a changed amount.
		if (entry.amount() != written || !cycle.due().toString().equals(entry.dateNext())) return new Leave("edited by hand");
		if (owed <= 0) return new Delete(entry.id());
		if (owed == written) return new Leave("up to date");
		return new Update(entry.id(), cycle, owed);
	}

	/** Payment owed for the statement: the negated cleared balance as of the close (card balances are negative). */
	private static long owedAtClose(Account card, StatementCycle cycle, List<Transaction> cardTransactions) {
		long clearedAfterClose = cardTransactions.stream()
				.filter(t -> !TRUE.equals(t.deleted()))
				.filter(t -> "cleared".equals(t.cleared()) || "reconciled".equals(t.cleared()))
				.filter(t -> LocalDate.parse(t.date()).isAfter(cycle.close()))
				.mapToLong(Transaction::amount)
				.sum();
		return -(card.clearedBalance() - clearedAfterClose);
	}
}
