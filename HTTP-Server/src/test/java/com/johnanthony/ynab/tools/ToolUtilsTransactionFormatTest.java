package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabModels.Transaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolUtilsTransactionFormatTest {

	private final ToolUtils utils = new ToolUtils(null, "");

	private static Transaction tx(String cleared, Boolean approved, Long amount, String payee, String memo, String categoryName, String accountName) {
		return new Transaction("t1", "2026-04-15", amount, memo, cleared, approved,
				"acc-id", accountName, "pay-id", payee, "cat-id", categoryName,
				null, false, List.of());
	}

	@Test
	@DisplayName("formatTransactionRow: fully populated row gets currency amount + boolean cleared/approved")
	void formatTransactionRowBasic() {
		Transaction raw = tx("cleared", true, -4250L, "Chipotle", "lunch", "Restaurants", "Credit Card");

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
		Transaction raw = tx("uncleared", false, 0L, null, null, null, "A");

		Map<String, Object> out = utils.formatTransactionRow(raw);

		assertThat(out).containsEntry("cleared", false);
		assertThat(out).containsEntry("approved", false);
		assertThat(out).containsEntry("amount", "$0.00");
	}

	@Test
	@DisplayName("formatTransactionRow: 'reconciled' state is treated as cleared=true (reconciled is stricter, not separate)")
	void formatTransactionRowReconciledIsCleared() {
		Transaction raw = tx("reconciled", true, -1000L, "X", null, "Y", "Z");

		assertThat(utils.formatTransactionRow(raw)).containsEntry("cleared", true);
	}

	@Test
	@DisplayName("formatTransactionRow exposes raw cleared_status ('cleared'/'uncleared'/'reconciled') alongside the collapsed boolean — lets agents distinguish reconciled from cleared")
	void formatTransactionRowExposesClearedStatus() {
		assertThat(utils.formatTransactionRow(tx("cleared", true, -100L, "P", null, "C", "A")))
				.containsEntry("cleared_status", "cleared").containsEntry("cleared", true);
		assertThat(utils.formatTransactionRow(tx("uncleared", true, -100L, "P", null, "C", "A")))
				.containsEntry("cleared_status", "uncleared").containsEntry("cleared", false);
		assertThat(utils.formatTransactionRow(tx("reconciled", true, -100L, "P", null, "C", "A")))
				.containsEntry("cleared_status", "reconciled").containsEntry("cleared", true);
	}
}
