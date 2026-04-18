package com.johnanthony.ynab.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.johnanthony.ynab.client.YnabClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExportToolsEdgeCasesTest {

	private static final String DEFAULT_BUDGET = "default-budget";

	@TempDir
	Path tmp;

	private YnabClient client;
	private ExportTools tools;
	private ExportTools toolsNoDefault;
	private final ObjectMapper objectMapper = new ObjectMapper();

	@BeforeEach
	void setUp() {
		client = mock(YnabClient.class);
		tools = new ExportTools(new ToolUtils(client, DEFAULT_BUDGET), tmp.toString(), objectMapper);
		toolsNoDefault = new ExportTools(new ToolUtils(client, ""), tmp.toString(), objectMapper);
	}

	private static Map<String, Object> tx(String date, long amount, String payee, String memo, String categoryName) {
		Map<String, Object> t = new HashMap<>();
		t.put("id", "t-" + date);
		t.put("date", date);
		t.put("amount", amount);
		t.put("payee_name", payee);
		t.put("memo", memo);
		t.put("category_name", categoryName);
		t.put("account_name", "Credit");
		t.put("cleared", "cleared");
		t.put("approved", true);
		t.put("deleted", false);
		t.put("transfer_account_id", null);
		t.put("subtransactions", List.of());
		return t;
	}

	@Test
	@DisplayName("CSV escaping: payee name with a comma is wrapped in quotes to preserve column boundaries")
	void csvEscapesComma() throws IOException {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-15", -1000L, "Smith, John & Co", null, "Misc")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null);

		String content = Files.readString(Path.of((String) result.get("path")));
		assertThat(content).contains("\"Smith, John & Co\"");
	}

	@Test
	@DisplayName("CSV escaping: double quote inside a value is doubled per RFC 4180")
	void csvEscapesQuote() throws IOException {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-15", -1000L, "The \"Best\" Store", null, "Misc")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null);

		String content = Files.readString(Path.of((String) result.get("path")));
		assertThat(content).contains("\"The \"\"Best\"\" Store\"");
	}

	@Test
	@DisplayName("CSV escaping: embedded newline in a field forces quoting to keep the row intact")
	void csvEscapesNewline() throws IOException {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				tx("2026-01-15", -1000L, "Payee", "line1\nline2", "Misc")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null);

		String content = Files.readString(Path.of((String) result.get("path")));
		assertThat(content).contains("\"line1\nline2\"");
	}

	@Test
	@DisplayName("end_date < start_date is rejected with BadInput (field=end_date)")
	void rejectsEndBeforeStart() {
		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-02-01", "2026-01-01", null, null, null, null, null, null);

		Map<String, Object> err = (Map<String, Object>) result.get("error");
		assertThat(err).containsEntry("type", "BadInput").containsEntry("field", "end_date");
	}

	@Test
	@DisplayName("fields projection: unknown column is rejected with BadInput and lists available columns")
	void rejectsUnknownField() {
		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, List.of("date", "bogus_column"), null);

		Map<String, Object> err = (Map<String, Object>) result.get("error");
		assertThat(err).containsEntry("type", "BadInput").containsEntry("field", "fields");
		assertThat((List<String>) err.get("candidates")).contains("date", "amount", "amount_milliunits");
	}

	@Test
	@DisplayName("No budget_id and no default: returns structured missingBudget error with field=budget_id")
	void missingBudgetReturnsBadInput() {
		Map<String, Object> result = (Map<String, Object>) toolsNoDefault.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null);

		Map<String, Object> err = (Map<String, Object>) result.get("error");
		assertThat(err).containsEntry("type", "BadInput").containsEntry("field", "budget_id");
	}
}
