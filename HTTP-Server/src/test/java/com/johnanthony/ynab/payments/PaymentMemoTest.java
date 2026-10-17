package com.johnanthony.ynab.payments;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentMemoTest {

	@Test
	@DisplayName("the memo names the close date and the dollar amount written, with thousands separators, and parses back")
	void formatsAndParsesBack() {
		String memo = PaymentMemo.format(LocalDate.parse("2026-10-16"), 1_234_560);

		assertThat(memo).isEqualTo("auto: statement closed 2026-10-16 ($1,234.56)");
		assertThat(PaymentMemo.parse(memo)).contains(new PaymentMemo(LocalDate.parse("2026-10-16"), 1_234_560));
	}

	@Test
	@DisplayName("anything not in exactly the scheduler's form is not its memo")
	void foreignMemosDoNotParse() {
		assertThat(PaymentMemo.parse(null)).isEmpty();
		assertThat(PaymentMemo.parse("my payroll")).isEmpty();
		assertThat(PaymentMemo.parse("auto: statement closed soon ($5.00)")).isEmpty();
	}
}
