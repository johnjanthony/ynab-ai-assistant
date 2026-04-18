package com.johnanthony.ynab.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolUtilsFrequencyTest {

	private final ToolUtils utils = new ToolUtils(null, "");

	@Test
	@DisplayName("never frequency: single occurrence on date_next regardless of window")
	void neverReturnsSingleOccurrence() {
		List<LocalDate> result = utils.expandOccurrences("never", LocalDate.of(2026, 4, 16), LocalDate.of(2026, 12, 31));
		assertThat(result).containsExactly(LocalDate.of(2026, 4, 16));
	}

	@Test
	@DisplayName("daily frequency: one occurrence per calendar day with no gaps or duplicates")
	void dailyTwoWeekWindow() {
		List<LocalDate> result = utils.expandOccurrences("daily", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 14));
		List<LocalDate> expected = new ArrayList<>();
		for (int d = 1; d <= 14; d++) {
			expected.add(LocalDate.of(2026, 4, d));
		}
		assertThat(result).containsExactlyElementsOf(expected);
	}

	@Test
	@DisplayName("weekly frequency: 7-day spacing, same day-of-week each time")
	void weekly() {
		List<LocalDate> result = utils.expandOccurrences("weekly", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 29));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 4, 1),
				LocalDate.of(2026, 4, 8),
				LocalDate.of(2026, 4, 15),
				LocalDate.of(2026, 4, 22),
				LocalDate.of(2026, 4, 29));
	}

	@Test
	@DisplayName("everyOtherWeek: fires every 14 days, stops at (not beyond) through_date")
	void everyOtherWeek() {
		List<LocalDate> result = utils.expandOccurrences("everyOtherWeek", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 13));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 4, 1),
				LocalDate.of(2026, 4, 15),
				LocalDate.of(2026, 4, 29),
				LocalDate.of(2026, 5, 13));
	}

	@Test
	@DisplayName("every4Weeks: fires every 28 days, distinct from monthly")
	void every4Weeks() {
		List<LocalDate> result = utils.expandOccurrences("every4Weeks", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 6, 24));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 4, 1),
				LocalDate.of(2026, 4, 29),
				LocalDate.of(2026, 5, 27),
				LocalDate.of(2026, 6, 24));
	}

	@Test
	@DisplayName("through_date is inclusive upper bound; one day past is omitted")
	void throughDateExcludesFuture() {
		List<LocalDate> result = utils.expandOccurrences("weekly", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 7));
		assertThat(result).containsExactly(LocalDate.of(2026, 4, 1));
	}

	@Test
	@DisplayName("unknown frequency raises rather than silently returning empty or guessing")
	void unknownFrequencyRaises() {
		assertThatThrownBy(() -> utils.expandOccurrences("weirdly", LocalDate.of(2026, 4, 1), LocalDate.of(2026, 5, 1)))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("weirdly");
	}

	@Test
	@DisplayName("monthly: anchors to original day-of-month; 15th-of-month stays on 15th")
	void monthlyPreservesDayOfMonth() {
		List<LocalDate> result = utils.expandOccurrences("monthly", LocalDate.of(2026, 1, 15), LocalDate.of(2026, 6, 15));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 1, 15),
				LocalDate.of(2026, 2, 15),
				LocalDate.of(2026, 3, 15),
				LocalDate.of(2026, 4, 15),
				LocalDate.of(2026, 5, 15),
				LocalDate.of(2026, 6, 15));
	}

	@Test
	@DisplayName("monthly Jan31: Feb clamps to 28, March returns to 31 (re-anchored, not chained)")
	void monthlyHandlesJan31ToFeb() {
		List<LocalDate> result = utils.expandOccurrences("monthly", LocalDate.of(2026, 1, 31), LocalDate.of(2026, 3, 31));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 1, 31),
				LocalDate.of(2026, 2, 28),
				LocalDate.of(2026, 3, 31));
	}

	@Test
	@DisplayName("everyOtherMonth: skips intervening month, same day-of-month two months apart")
	void everyOtherMonth() {
		List<LocalDate> result = utils.expandOccurrences("everyOtherMonth", LocalDate.of(2026, 1, 10), LocalDate.of(2026, 7, 10));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 1, 10),
				LocalDate.of(2026, 3, 10),
				LocalDate.of(2026, 5, 10),
				LocalDate.of(2026, 7, 10));
	}

	@Test
	@DisplayName("yearly: one occurrence per calendar year on same month and day")
	void yearly() {
		List<LocalDate> result = utils.expandOccurrences("yearly", LocalDate.of(2024, 4, 1), LocalDate.of(2027, 4, 1));
		assertThat(result).containsExactly(
				LocalDate.of(2024, 4, 1),
				LocalDate.of(2025, 4, 1),
				LocalDate.of(2026, 4, 1),
				LocalDate.of(2027, 4, 1));
	}

	@Test
	@DisplayName("twiceAMonth: pair per month — anchor day and anchor+15d, both within month")
	void twiceAMonthTwoMonthWindow() {
		List<LocalDate> result = utils.expandOccurrences("twiceAMonth", LocalDate.of(2026, 4, 5), LocalDate.of(2026, 5, 31));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 4, 5), LocalDate.of(2026, 4, 20),
				LocalDate.of(2026, 5, 5), LocalDate.of(2026, 5, 20));
	}

	@Test
	@DisplayName("twiceAMonth: anchor resets from original each month — no drift across 31-day months")
	void twiceAMonthDoesNotDriftAcross31DayMonth() {
		List<LocalDate> result = utils.expandOccurrences("twiceAMonth", LocalDate.of(2026, 4, 5), LocalDate.of(2026, 6, 30));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 4, 5), LocalDate.of(2026, 4, 20),
				LocalDate.of(2026, 5, 5), LocalDate.of(2026, 5, 20),
				LocalDate.of(2026, 6, 5), LocalDate.of(2026, 6, 20));
	}

	@Test
	@DisplayName("twiceAMonth: second-of-pair past through_date is omitted (first still emitted)")
	void twiceAMonthSecondOccurrencePastThroughDateExcluded() {
		List<LocalDate> result = utils.expandOccurrences("twiceAMonth", LocalDate.of(2026, 4, 5), LocalDate.of(2026, 4, 15));
		assertThat(result).containsExactly(LocalDate.of(2026, 4, 5));
	}

	@Test
	@DisplayName("twiceAMonth anchor-on-31st: Feb clamps to 28, March returns to 31 — no drift")
	void twiceAMonthAnchorOn31stRollsThroughFeb() {
		List<LocalDate> result = utils.expandOccurrences("twiceAMonth", LocalDate.of(2026, 1, 31), LocalDate.of(2026, 3, 31));
		assertThat(result).containsExactly(
				LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 15),
				LocalDate.of(2026, 2, 28), LocalDate.of(2026, 3, 15),
				LocalDate.of(2026, 3, 31));
	}
}
