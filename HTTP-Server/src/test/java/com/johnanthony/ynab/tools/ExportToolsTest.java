package com.johnanthony.ynab.tools;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabModels.Category;
import com.johnanthony.ynab.client.YnabModels.CategoryGroup;
import com.johnanthony.ynab.client.YnabModels.Subtransaction;
import com.johnanthony.ynab.client.YnabModels.Transaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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

	private static Transaction sampleTx(String date, long amount, String payee, String categoryName) {
		return new Transaction("t-" + date + "-" + payee, date, amount, null, "cleared", true,
				null, "Credit", null, payee, null, categoryName,
				null, false, List.of());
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
				"2026-01-01", "2026-02-28", null, null, null, null, null, null, null, null);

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
				"2026-01-01", "2026-01-31", null, null, null, null, null, null, null, "json");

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

		Map<String, Object> r1 = (Map<String, Object>) tools.exportTransactions("2026-01-01", "2026-01-31", null, null, null, null, null, null, null, null);
		Map<String, Object> r2 = (Map<String, Object>) tools.exportTransactions("2026-01-01", "2026-01-31", null, null, null, null, null, null, null, null);

		assertThat(r1.get("path")).isEqualTo(r2.get("path"));
	}

	@Test
	@DisplayName("Category filter appears in the filename so filtered exports are identifiable at a glance")
	void filterInFilename() {
		String grocUuid = "22222222-2222-2222-2222-222222222222";
		when(client.getCategories(DEFAULT_BUDGET)).thenReturn(List.of(
				new CategoryGroup(null, "Everyday", false, false, List.of(
						new Category(grocUuid, "Groceries", null, false, false, null, null, null)))));
		when(client.getCategoryTransactions(DEFAULT_BUDGET, grocUuid, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -5000L, "Aldi", "Groceries")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, "Groceries", null, null, null, null, null);

		String path = (String) result.get("path");
		assertThat(path).contains("Groceries");
	}

	@Test
	@DisplayName("expand_splits=true: one row per subtransaction; is_subtransaction column added to schema")
	void expandSplits() {
		Transaction split = new Transaction("tx-split", "2026-01-10", -5000L, null, "cleared", true,
				null, "Credit", null, "Target", null, "Split",
				null, false, List.of(
						new Subtransaction(null, -3000L, null, null, null, null, "Groceries", false),
						new Subtransaction(null, -2000L, null, null, null, null, "Household", false)));
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(split));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, true, null, null);

		assertThat((List<String>) result.get("columns")).contains("is_subtransaction");
		assertThat(result).containsEntry("count", 2);
	}

	@Test
	@DisplayName("fields projection: only requested columns appear in output")
	void fieldsProjection() throws IOException {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -4250L, "Chipotle", "Restaurants")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null,
				List.of("date", "amount_milliunits", "category_name"), null);

		assertThat((List<String>) result.get("columns")).containsExactly("date", "amount_milliunits", "category_name");
		List<Map<String, String>> rows = parseCsv(Path.of((String) result.get("path")));
		assertThat(rows.get(0).keySet()).containsExactlyInAnyOrder("date", "amount_milliunits", "category_name");
	}

	@Test
	@DisplayName("10k row cap: larger result sets are truncated and truncated=true is reported")
	void tenThousandCapTruncates() {
		List<Transaction> many = new ArrayList<>();
		for (int i = 0; i < 12000; i++) {
			int day = (i % 28) + 1;
			String dayStr = day < 10 ? "0" + day : Integer.toString(day);
			many.add(sampleTx("2026-01-" + dayStr, -100L, "P" + i, "Groceries"));
		}
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(many);

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-12-31", null, null, null, null, null, null, null, null);

		assertThat(result).containsEntry("count", 10000).containsEntry("truncated", true);
	}

	@Test
	@DisplayName("Unsupported format (xml) rejected with BadInput before any file is written")
	void rejectsInvalidFormat() {
		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null, null, "xml");

		assertThat((Map<String, Object>) result.get("error")).containsEntry("type", "BadInput");
	}

	@Test
	@DisplayName("first_row_preview included in result so the caller can sanity-check without reading the file")
	void firstRowPreviewIncluded() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				sampleTx("2026-01-15", -4250L, "Chipotle", "Restaurants")));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null, null, null);

		Map<String, Object> preview = (Map<String, Object>) result.get("first_row_preview");
		assertThat(preview).containsEntry("payee_name", "Chipotle");
		assertThat(((Number) preview.get("amount_milliunits")).longValue()).isEqualTo(-4250L);
	}

	private static Transaction txWithFlags(String date, long amount, String payee, String clearedStatus, boolean approved) {
		return new Transaction("t-" + date + "-" + payee, date, amount, null, clearedStatus, approved,
				null, "Credit", null, payee, null, "Restaurants",
				null, false, List.of());
	}

	@Test
	@DisplayName("exportTransactions cleared=true: only cleared OR reconciled rows written to file")
	void exportFilterClearedTrue() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				txWithFlags("2026-01-05", -100L, "Alpha", "cleared", true),
				txWithFlags("2026-01-06", -100L, "Beta", "uncleared", true),
				txWithFlags("2026-01-07", -100L, "Gamma", "reconciled", true)));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, true, null, null, null, null);

		assertThat(result).containsEntry("count", 2);
	}

	@Test
	@DisplayName("exportTransactions approved=false: only rows needing approval written to file")
	void exportFilterApprovedFalse() {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				txWithFlags("2026-01-05", -100L, "Approved", "cleared", true),
				txWithFlags("2026-01-06", -100L, "NeedsApproval", "cleared", false)));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, false, null, null, null);

		assertThat(result).containsEntry("count", 1);
		Map<String, Object> preview = (Map<String, Object>) result.get("first_row_preview");
		assertThat(preview).containsEntry("payee_name", "NeedsApproval");
	}

	@Test
	@DisplayName("exportTransactions: default columns include cleared_status alongside the collapsed cleared boolean")
	void exportIncludesClearedStatusColumn() throws IOException {
		when(client.getTransactionsSince(DEFAULT_BUDGET, "2026-01-01")).thenReturn(List.of(
				txWithFlags("2026-01-05", -100L, "Alpha", "reconciled", true)));

		Map<String, Object> result = (Map<String, Object>) tools.exportTransactions(
				"2026-01-01", "2026-01-31", null, null, null, null, null, null, null, null);

		List<String> cols = (List<String>) result.get("columns");
		assertThat(cols).contains("cleared", "cleared_status", "approved");

		List<Map<String, String>> rows = parseCsv(Path.of((String) result.get("path")));
		assertThat(rows.get(0)).containsEntry("cleared_status", "reconciled").containsEntry("cleared", "true");
	}

	@Test
	@DisplayName("unexpanded WinSW placeholder falls back to the documented default export dir")
	void unexpandedPlaceholderFallsBackToDefault() {
		ExportTools t = new ExportTools(new ToolUtils(client, DEFAULT_BUDGET), "%YNAB_EXPORT_DIR%", objectMapper);

		assertThat(t.exportDir())
				.as("an unexpanded %VAR% must not be treated as a relative path under the service CWD")
				.isEqualTo("C:/Work/YNAB/exports");
	}

	@Test
	@DisplayName("a relative export dir falls back instead of resolving under the service working directory")
	void relativeExportDirFallsBackToDefault() {
		ExportTools t = new ExportTools(new ToolUtils(client, DEFAULT_BUDGET), "exports", objectMapper);

		assertThat(t.exportDir()).isEqualTo("C:/Work/YNAB/exports");
	}

	@Test
	@DisplayName("an absolute configured export dir is honoured unchanged")
	void absoluteExportDirIsHonoured() {
		ExportTools t = new ExportTools(new ToolUtils(client, DEFAULT_BUDGET), tmp.toString(), objectMapper);

		assertThat(t.exportDir()).isEqualTo(tmp.toString());
	}

	@Test
	@DisplayName("a blank export dir falls back to the documented default")
	void blankExportDirFallsBackToDefault() {
		ExportTools t = new ExportTools(new ToolUtils(client, DEFAULT_BUDGET), "   ", objectMapper);

		assertThat(t.exportDir()).isEqualTo("C:/Work/YNAB/exports");
	}
}
