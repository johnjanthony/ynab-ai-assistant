package com.johnanthony.ynab.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolUtilsFormattingTest {

	private final ToolUtils utils = new ToolUtils(null, "");

	@Test
	@DisplayName("formatCurrency: positive milliunits render as $X.XX with no sign prefix")
	void formatCurrencyPositive() {
		assertThat(utils.formatCurrency(12500)).isEqualTo("$12.50");
	}

	@Test
	@DisplayName("formatCurrency: negative renders with leading - before $ (e.g. -$4.20)")
	void formatCurrencyNegative() {
		assertThat(utils.formatCurrency(-4200)).isEqualTo("-$4.20");
	}

	@Test
	@DisplayName("formatCurrency: zero formats as $0.00 (never empty or -$0.00)")
	void formatCurrencyZero() {
		assertThat(utils.formatCurrency(0)).isEqualTo("$0.00");
	}

	@Test
	@DisplayName("formatCurrency: null milliunits safely format as $0.00 rather than raising")
	void formatCurrencyNull() {
		assertThat(utils.formatCurrency(null)).isEqualTo("$0.00");
	}

	@Test
	@DisplayName("formatCurrency: amounts over $1,000 include comma thousands separator")
	void formatCurrencyThousandsSeparator() {
		assertThat(utils.formatCurrency(1_234_560)).isEqualTo("$1,234.56");
	}

	@Test
	@DisplayName("formatCurrency: large negative amounts use thousands separator with -$ prefix and half-up rounding")
	void formatCurrencyLargeNegative() {
		assertThat(utils.formatCurrency(-12_345_678)).isEqualTo("-$12,345.68");
	}

	@Test
	@DisplayName("parseDate: well-formed YYYY-MM-DD passes through unchanged")
	void parseDateValid() {
		assertThat(utils.parseDate("2026-04-16")).isEqualTo("2026-04-16");
	}

	@Test
	@DisplayName("parseDate: non-ISO formats (MM/DD/YYYY) are rejected with a hint at the expected shape")
	void parseDateInvalidFormat() {
		assertThatThrownBy(() -> utils.parseDate("04/16/2026"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("YYYY-MM-DD");
	}

	@Test
	@DisplayName("parseDate: calendar-impossible dates (month 13) are rejected — real calendar validation, not just format")
	void parseDateInvalidMonth() {
		assertThatThrownBy(() -> utils.parseDate("2026-13-01")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("parseDate: empty string is rejected outright — no silent default")
	void parseDateEmpty() {
		assertThatThrownBy(() -> utils.parseDate("")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("parseMonth: full ISO date with day=01 is accepted unchanged")
	void parseMonthFullIso() {
		assertThat(utils.parseMonth("2026-03-01")).isEqualTo("2026-03-01");
	}

	@Test
	@DisplayName("parseMonth: short YYYY-MM form is normalised to YYYY-MM-01")
	void parseMonthYyyyMm() {
		assertThat(utils.parseMonth("2026-03")).isEqualTo("2026-03-01");
	}

	@Test
	@DisplayName("parseMonth: 'current' sentinel passes through — YNAB API understands it")
	void parseMonthCurrent() {
		assertThat(utils.parseMonth("current")).isEqualTo("current");
	}

	@Test
	@DisplayName("parseMonth: YNAB requires day=01; other days rejected to prevent silent off-by-one")
	void parseMonthInvalidDay() {
		assertThatThrownBy(() -> utils.parseMonth("2026-03-15")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("parseMonth: free-text month names are rejected — only ISO and 'current'")
	void parseMonthInvalidFormat() {
		assertThatThrownBy(() -> utils.parseMonth("March 2026")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	@DisplayName("parseMonth: empty string is rejected — no silent default")
	void parseMonthEmpty() {
		assertThatThrownBy(() -> utils.parseMonth("")).isInstanceOf(IllegalArgumentException.class);
	}
}
