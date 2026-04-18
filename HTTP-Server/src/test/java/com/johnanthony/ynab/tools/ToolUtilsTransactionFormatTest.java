package com.johnanthony.ynab.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolUtilsTransactionFormatTest {

	private final ToolUtils utils = new ToolUtils(null, "");

	@Test
	@DisplayName("formatTransactionRow: fully populated row gets currency amount + boolean cleared/approved")
	void formatTransactionRowBasic() {
		Map<String, Object> raw = new HashMap<>();
		raw.put("id", "t1");
		raw.put("date", "2026-04-15");
		raw.put("amount", -4250);
		raw.put("payee_name", "Chipotle");
		raw.put("memo", "lunch");
		raw.put("category_name", "Restaurants");
		raw.put("account_name", "Credit Card");
		raw.put("cleared", "cleared");
		raw.put("approved", true);

		Map<String, Object> out = utils.formatTransactionRow(raw);

		assertThat(out).containsEntry("date", "2026-04-15");
		assertThat(out).containsEntry("payee_name", "Chipotle");
		assertThat(out).containsEntry("memo", "lunch");
		assertThat(out).containsEntry("category_name", "Restaurants");
		assertThat(out).containsEntry("account_name", "Credit Card");
		assertThat(out).containsEntry("amount", "-$4.25");
		assertThat(out).containsEntry("cleared", true);
		assertThat(out).containsEntry("approved", true);
	}

	@Test
	@DisplayName("formatTransactionRow: uncleared + unapproved with nulls — nulls pass through, 'uncleared' maps to false")
	void formatTransactionRowUncleared() {
		Map<String, Object> raw = new HashMap<>();
		raw.put("date", "2026-04-15");
		raw.put("amount", 0);
		raw.put("payee_name", null);
		raw.put("memo", null);
		raw.put("category_name", null);
		raw.put("account_name", "A");
		raw.put("cleared", "uncleared");
		raw.put("approved", false);

		Map<String, Object> out = utils.formatTransactionRow(raw);

		assertThat(out).containsEntry("cleared", false);
		assertThat(out).containsEntry("approved", false);
		assertThat(out).containsEntry("amount", "$0.00");
	}

	@Test
	@DisplayName("formatTransactionRow: 'reconciled' state is treated as cleared=true (reconciled is stricter, not separate)")
	void formatTransactionRowReconciledIsCleared() {
		Map<String, Object> raw = new HashMap<>();
		raw.put("date", "2026-04-15");
		raw.put("amount", -1000);
		raw.put("payee_name", "X");
		raw.put("memo", null);
		raw.put("category_name", "Y");
		raw.put("account_name", "Z");
		raw.put("cleared", "reconciled");
		raw.put("approved", true);

		assertThat(utils.formatTransactionRow(raw)).containsEntry("cleared", true);
	}
}
