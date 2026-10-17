package com.johnanthony.ynab.payments;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;

/**
 * One statement of a card: the date it closed and the date its payment falls due. A date "falls on
 * day N" when it is day N of its month, or the month's last day when the month is shorter than N.
 */
public record StatementCycle(StatementTerms terms, LocalDate close, LocalDate due) {

	/** The cycle that closed most recently before {@code today}. A run on the closing day itself gets the previous one. */
	public static StatementCycle current(LocalDate today, StatementTerms terms) {
		YearMonth month = YearMonth.from(today);
		LocalDate close = dayOf(month, terms.closeDay());
		if (!close.isBefore(today)) close = dayOf(month.minusMonths(1), terms.closeDay());
		return closingOn(close, terms);
	}

	/** The cycle closing on {@code close}; it falls due on the first due day strictly after that. */
	private static StatementCycle closingOn(LocalDate close, StatementTerms terms) {
		YearMonth month = YearMonth.from(close);
		LocalDate due = dayOf(month, terms.dueDay());
		if (!due.isAfter(close)) due = dayOf(month.plusMonths(1), terms.dueDay());
		return new StatementCycle(terms, close, due);
	}

	private static LocalDate dayOf(YearMonth month, int day) {
		return month.atDay(Math.min(day, month.lengthOfMonth()));
	}

	public StatementCycle previous() {
		return closingOn(dayOf(YearMonth.from(close).minusMonths(1), terms.closeDay()), terms);
	}

	public StatementCycle next() {
		return closingOn(dayOf(YearMonth.from(close).plusMonths(1), terms.closeDay()), terms);
	}

	/**
	 * True while the close is fully past and the due date is still ahead. YNAB accepts only future
	 * dates on a scheduled transaction, and on the due date it has already turned the entry into a
	 * register transaction, so there is nothing left to write.
	 */
	public boolean acceptsWrites(LocalDate today) {
		return close.isBefore(today) && today.isBefore(due);
	}

	/**
	 * Whether a payment dated {@code paymentDate} pays this cycle: its due date is strictly nearer than
	 * the previous cycle's and no farther than the next one's. Nearest due date rather than a window
	 * after the close, because one cycle's due date can sit a day or two before the next close, and an
	 * autopay that posts late would otherwise be counted against the wrong statement.
	 */
	public boolean owns(LocalDate paymentDate) {
		long mine = daysApart(paymentDate, due);
		return mine < daysApart(paymentDate, previous().due()) && mine <= daysApart(paymentDate, next().due());
	}

	private static long daysApart(LocalDate a, LocalDate b) {
		return Math.abs(ChronoUnit.DAYS.between(a, b));
	}
}
