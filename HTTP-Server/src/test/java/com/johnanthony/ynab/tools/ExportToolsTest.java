package com.johnanthony.ynab.tools;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.johnanthony.ynab.client.YnabClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExportToolsTest {

	private static final String DEFAULT_BUDGET = "default-budget";

	@TempDir
	Path tmp;

	private YnabClient client;
	private ExportTools tools;
	private final ObjectMapper objectMapper = new ObjectMapper();

	@BeforeEach
	void setUp() {
		client = mock(YnabClient.class);
		tools = new ExportTools(new ToolUtils(client, DEFAULT_BUDGET), tmp.toString(), objectMapper);
	}

	private static Map<String, Object> sampleTx(String date, long amount, String payee, String categoryName) {
		Map<String, Object> t = new HashMap<>();
		t.put("id", "t-" + date + "-" + payee);
		t.put("date", date);
		t.put("amount", amount);
		t.put("payee_name", payee);
		t.put("memo", null);
		t.put("category_name", categoryName);
		t.put("account_name", "Credit");
		t.put("cleared", "cleared");
		t.put("approved", true);
		t.put("deleted", false);
		t.put("transfer_account_id", null);
		t.put("subtransactions", List.of());
		return t;
	}

	private static List<Map<String, String>> parseCsv(Path path) throws IOException {
		List<String> lines = Files.readAllLines(path);
		if (lines.isEmpty()) return List.of();
		String[] headers = lines.get(0).split(",", -1);
		List<Map<String, String>> rows = new ArrayList<>();
		for (int i = 1; i < lines.size(); i++) {
			String[] values = lines.get(i).split(",", -1);
			Map<String, String> row = new LinkedHashMap<>();
			for (int j = 0; j < headers.length && j < values.length; j++) {
				row.put(headers[j], values[j]);
			}
			rows.add(row);
		}
		return rows;
	}

	@Test
	@DisplayName("CSV export contains expected columns (amount + amount_milliunits), one row per tx, writes a real file")
	void writesCsvWithExpectedColumns() throws IOException {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -4250L, "Chipotle", "Restaurants"),
				sampleTx("2026-02-03", -3150L, "Panera", "Restaurants")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-02-28", null, null, null, null, null, null);

		assertThat(result).containsEntry("count", 2).containsEntry("truncated", false);
		List<String> cols = (List<String>) result.get("columns");
		assertThat(cols).contains("date", "amount", "amount_milliunits").doesNotContain("is_subtransaction");

		Path path = Path.of((String) result.get("path"));
		assertThat(path).exists();
		List<Map<String, String>> rows = parseCsv(path);
		assertThat(rows).hasSize(2);
		assertThat(rows.get(0)).containsEntry("amount", "-4.25").containsEntry("amount_milliunits", "-4250");
	}

	@Test
	@DisplayName("JSON format writes an array with amount as dollars (float) and amount_milliunits as integer")
	void jsonFormat() throws IOException {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -4250L, "Chipotle", "Restaurants")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, "json");

		assertThat((String) result.get("path")).endsWith(".json");
		List<Map<String, Object>> payload = objectMapper.readValue(Path.of((String) result.get("path")).toFile(),
				new TypeReference<List<Map<String, Object>>>() {});
		assertThat(payload).hasSize(1);
		assertThat(((Number) payload.get(0).get("amount")).doubleValue()).isEqualTo(-4.25);
		assertThat(((Number) payload.get(0).get("amount_milliunits")).longValue()).isEqualTo(-4250L);
	}

	@Test
	@DisplayName("Deterministic filename: same date range twice yields identical path (overwrite, not accumulate)")
	void filenameDeterministic() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -4250L, "Chipotle", "Restaurants")));

		Map<String, Object> r1 = (Map<String, Object>) tools.exportTransactions("2026-01-01", "2026-01-31", null, null, null, null, null, null);
		Map<String, Object> r2 = (Map<String, Object>) tools.exportTransactions("2026-01-01", "2026-01-31", null, null, null, null, null, null);

		assertThat(r1.get("path")).isEqualTo(r2.get("path"));
	}

	@Test
	@DisplayName("Category filter appears in the filename so filtered exports are identifiable at a glance")
	void filterInFilename() {
		String grocUuid = "22222222-2222-2222-2222-222222222222";
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				Map.of("name", "Everyday", "deleted", false, "hidden", false, "categories", List.of(
						Map.of("id", grocUuid, "name", "Groceries", "deleted", false, "hidden", false)))));
		when(client.getCategoryTransactions(DEFAULT_BUDGET, grocUuid, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -5000L, "Aldi", "Groceries")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, "Groceries", null, null, null);

		String path = (String) result.get("path");
		assertThat(path).contains("Groceries");
	}

	@Test
	@DisplayName("expand_splits=true: one row per subtransaction; is_subtransaction column added to schema")
	void expandSplits() {
		Map<String, Object> split = new HashMap<>();
		split.put("id", "tx-split");
		split.put("date", "2026-01-10");
		split.put("amount", -5000L);
		split.put("payee_name", "Target");
		split.put("memo", null);
		split.put("category_name", "Split");
		split.put("account_name", "Credit");
		split.put("cleared", "cleared");
		split.put("approved", true);
		split.put("deleted", false);
		split.put("transfer_account_id", null);
		List<Map<String, Object>> subs = new ArrayList<>();
		Map<String, Object> s1 = new HashMap<>();
		s1.put("amount", -3000L);
		s1.put("category_name", "Groceries");
		s1.put("memo", null);
		s1.put("deleted", false);
		subs.add(s1);
		Map<String, Object> s2 = new HashMap<>();
		s2.put("amount", -2000L);
		s2.put("category_name", "Household");
		s2.put("memo", null);
		s2.put("deleted", false);
		subs.add(s2);
		split.put("subtransactions", subs);
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(split));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, true, null, null);

		assertThat((List<String>) result.get("columns")).contains("is_subtransaction");
		assertThat(result).containsEntry("count", 2);
	}

	@Test
	@DisplayName("fields projection: only requested columns appear in output")
	void fieldsProjection() throws IOException {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -4250L, "Chipotle", "Restaurants")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null,
				List.of("date", "amount_milliunits", "category_name"), null);

		assertThat((List<String>) result.get("columns")).containsExactly("date", "amount_milliunits", "category_name");
		List<Map<String, String>> rows = parseCsv(Path.of((String) result.get("path")));
		assertThat(rows.get(0).keySet()).containsExactlyInAnyOrder("date", "amount_milliunits", "category_name");
	}

	@Test
	@DisplayName("10k row cap: larger result sets are truncated and truncated=true is reported")
	void tenThousandCapTruncates() {
		List<Map<String, Object>> many = new ArrayList<>();
		for (int i = 0; i < 12000; i++) {
			int day = (i % 28) + 1;
			String dayStr = day < 10 ? "0" + day : Integer.toString(day);
			many.add(sampleTx("2026-01-" + dayStr, -100L, "P" + i, "Groceries"));
		}
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(many);

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-12-31", null, null, null, null, null, null);

		assertThat(result).containsEntry("count", 10000).containsEntry("truncated", true);
	}

	@Test
	@DisplayName("Unsupported format (xml) rejected with BadInput before any file is written")
	void rejectsInvalidFormat() {
		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, "xml");

		assertThat((Map<String, Object>) result.get("error")).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("first_row_preview included in result so the caller can sanity-check without reading the file")
	void firstRowPreviewIncluded() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -4250L, "Chipotle", "Restaurants")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null);

		Map<String, Object> preview = (Map<String, Object>) result.get("first_row_preview");
		assertThat(preview).containsEntry("payee_name", "Chipotle");
		assertThat(((Number) preview.get("amount_milliunits")).longValue()).isEqualTo(-4250L);
	}
}
