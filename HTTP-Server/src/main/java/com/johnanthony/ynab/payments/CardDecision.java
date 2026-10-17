package com.johnanthony.ynab.payments;

/** What one card needs on one run, as decided by {@link PaymentPlanner}. */
public sealed interface CardDecision {

	/** No payment is recorded for the cycle and {@code amount} milliunits are owed. */
	record Create(StatementCycle cycle, long amount) implements CardDecision {}

	/** The scheduler's own unedited entry no longer matches the estimate. */
	record Update(String scheduledTransactionId, StatementCycle cycle, long amount) implements CardDecision {}

	/** The scheduler's own unedited entry is no longer needed: nothing is owed. */
	record Delete(String scheduledTransactionId) implements CardDecision {}

	/** The card takes part, but nothing needs doing today. */
	record Leave(String reason) implements CardDecision {}

	/** The card does not take part: not a linked credit card, or no statement line in its note. */
	record Ignore() implements CardDecision {}

	/** Something stops the payment from being recorded or kept correct; John is emailed. */
	record Problem(String message) implements CardDecision {}
}
