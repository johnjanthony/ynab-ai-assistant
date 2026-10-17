package com.johnanthony.ynab.payments;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class StatementCycleTest {

	private static LocalDate d(String iso) {
		return LocalDate.parse(iso);
	}

	@Test
	@DisplayName("a cycle whose due date has passed accepts no writes")
	void cycleAlreadyDue() {
		StatementCycle cycle = StatementCycle.current(d("2026-10-17"), new StatementTerms(22, 16));

		assertThat(cycle.close()).isEqualTo(d("2026-09-22"));
		assertThat(cycle.due()).isEqualTo(d("2026-10-16"));
		assertThat(cycle.acceptsWrites(d("2026-10-17"))).isFalse();
	}

	@Test
	@DisplayName("the day after the close opens the cycle, due next month")
	void dayAfterClose() {
		StatementCycle cycle = StatementCycle.current(d("2026-10-17"), new StatementTerms(16, 11));

		assertThat(cycle.close()).isEqualTo(d("2026-10-16"));
		assertThat(cycle.due()).isEqualTo(d("2026-11-11"));
		assertThat(cycle.acceptsWrites(d("2026-10-17"))).isTrue();
	}

	@Test
	@DisplayName("a run on the closing day itself still works on the previous cycle")
	void runOnClosingDay() {
		StatementCycle cycle = StatementCycle.current(d("2026-10-16"), new StatementTerms(16, 11));

		assertThat(cycle.close()).isEqualTo(d("2026-09-16"));
		assertThat(cycle.due()).isEqualTo(d("2026-10-11"));
	}

	@Test
	@DisplayName("on the due date the cycle accepts no writes: YNAB only takes future dates")
	void noWritesOnDueDate() {
		StatementCycle cycle = StatementCycle.current(d("2026-11-11"), new StatementTerms(16, 11));

		assertThat(cycle.close()).isEqualTo(d("2026-10-16"));
		assertThat(cycle.due()).isEqualTo(d("2026-11-11"));
		assertThat(cycle.acceptsWrites(d("2026-11-11"))).isFalse();
	}

	@Test
	@DisplayName("closing day 31 means the last day of a 30-day month")
	void closingDay31InThirtyDayMonth() {
		StatementCycle cycle = StatementCycle.current(d("2026-10-17"), new StatementTerms(31, 28));

		assertThat(cycle.close()).isEqualTo(d("2026-09-30"));
		assertThat(cycle.due()).isEqualTo(d("2026-10-28"));
	}

	@Test
	@DisplayName("closing day 31 in February closes on the 28th, the same day the previous cycle falls due")
	void closingDay31InFebruary() {
		StatementCycle cycle = StatementCycle.current(d("2027-03-05"), new StatementTerms(31, 28));

		assertThat(cycle.close()).isEqualTo(d("2027-02-28"));
		assertThat(cycle.due()).isEqualTo(d("2027-03-28"));
		assertThat(cycle.previous().due()).isEqualTo(d("2027-02-28"));
	}

	@Test
	@DisplayName("a due day after the closing day falls in the same month")
	void dueInSameMonth() {
		StatementCycle cycle = StatementCycle.current(d("2026-10-17"), new StatementTerms(2, 28));

		assertThat(cycle.close()).isEqualTo(d("2026-10-02"));
		assertThat(cycle.due()).isEqualTo(d("2026-10-28"));
	}

	@Test
	@DisplayName("a payment belongs to the cycle whose due date is nearest")
	void ownsByNearestDueDate() {
		StatementCycle monthEnd = StatementCycle.current(d("2027-03-05"), new StatementTerms(31, 28));
		assertThat(monthEnd.owns(d("2027-03-01"))).as("one day after the previous due date").isFalse();
		assertThat(monthEnd.owns(d("2027-03-27"))).isTrue();

		StatementCycle earlyMonth = StatementCycle.current(d("2026-10-17"), new StatementTerms(6, 4));
		assertThat(earlyMonth.owns(d("2026-11-04"))).isTrue();
		assertThat(earlyMonth.owns(d("2026-10-04"))).as("the previous cycle's due date").isFalse();
	}
}
