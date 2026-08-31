package com.johnanthony.ynab.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import com.johnanthony.ynab.client.YnabModels.Subtransaction;
import com.johnanthony.ynab.client.YnabModels.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bulk-export tool — writes a transaction range to a CSV or JSON file on
 * disk under the configured {@code ynab.export-dir} and returns metadata
 * (path, row count, truncation flag, first-row preview) rather than the
 * file contents. Intended for charting and offline analysis: the LLM
 * hands a downstream pandas/Plotly script the file path instead of
 * pulling 10k rows into conversation context. Caps at 10,000 rows;
 * {@code expand_splits} optionally unpacks subtransactions into
 * individual rows; {@code fields} projects to a subset of columns.
 */
@Component
public class ExportTools implements YnabToolBean {

	private final ToolUtils utils;
	private final YnabClient client;
	private final String exportDir;
	private final ObjectMapper objectMapper;

	private static final List<String> DEFAULT_COLUMNS = List.of(
			"date", "amount", "amount_milliunits", "payee_name",
			"category_name", "account_name", "memo", "cleared", "cleared_status", "approved"
	);

	private static final int MAX_ROWS = 10000;

	private static final Logger LOG = LoggerFactory.getLogger(ExportTools.class);

	/** Documented fallback so the Windows Service always writes to one predictable place. */
	static final String DEFAULT_EXPORT_DIR = "C:/Work/YNAB/exports";

	public ExportTools(ToolUtils utils, @Value("${ynab.export-dir:" + DEFAULT_EXPORT_DIR + "}") String exportDir, ObjectMapper objectMapper) {
		this.utils = utils;
		this.client = utils.getClient();
		this.exportDir = resolveExportDir(exportDir);
		this.objectMapper = objectMapper;
	}

	/**
	 * Validates the configured export directory. A non-absolute value is never resolved against the
	 * service working directory, because the most likely cause is an unexpanded WinSW {@code %VAR%}
	 * placeholder: WinSW expands {@code <env>} values against the service account's environment, which
	 * sees Machine-scope variables only, and silently leaves the literal string in place when the variable
	 * is User-scope. Left alone that wrote exports to {@code HTTP-Server/winsw/%YNAB_EXPORT_DIR%/}.
	 */
	private static String resolveExportDir(String configured) {
		if (configured == null || configured.isBlank()) {
			LOG.warn("ynab.export-dir is unset or blank; falling back to {}", DEFAULT_EXPORT_DIR);
			return DEFAULT_EXPORT_DIR;
		}

		String value = configured.trim();
		try {
			if (Path.of(value).isAbsolute()) return value;
		} catch (InvalidPathException e) {
			LOG.warn("ynab.export-dir='{}' is not a valid path ({}); falling back to {}", value, e.getMessage(), DEFAULT_EXPORT_DIR);
			return DEFAULT_EXPORT_DIR;
		}

		if (value.matches(".*%[A-Za-z_][A-Za-z0-9_]*%.*")) {
			LOG.warn("ynab.export-dir='{}' contains an unexpanded environment placeholder: set that variable at Machine scope, not User scope, so the Windows Service account can see it. Falling back to {}", value, DEFAULT_EXPORT_DIR);
		} else {
			LOG.warn("ynab.export-dir='{}' is not absolute; falling back to {} rather than resolving it under the service working directory", value, DEFAULT_EXPORT_DIR);
		}
		return DEFAULT_EXPORT_DIR;
	}

	/** Resolved export directory actually in use. Package-private for tests. */
	String exportDir() {
		return exportDir;
	}

	private String sanitizeSuffix(String fragment) {
		String out = fragment.replaceAll("[^A-Za-z0-9]+", "-").replaceAll("^-|-$", "");
		return out.length() > 30 ? out.substring(0, 30) : out;
	}

	private String buildFilename(String budgetId, String start, String end, String accountName, String categoryName, boolean expandSplits, String ext) {
		List<String> parts = new ArrayList<>();
		parts.add("transactions_" + budgetId.substring(0, 8) + "_" + start + "_" + end);
		if (accountName != null) parts.add(sanitizeSuffix(accountName));
		if (categoryName != null) parts.add(sanitizeSuffix(categoryName));
		if (expandSplits) parts.add("splits");
		return String.join("_", parts) + "." + ext;
	}

	private List<Map<String, Object>> buildRows(List<Transaction> txns, String start, String end, boolean expandSplits, Boolean clearedFilter, Boolean approvedFilter) {
		List<Map<String, Object>> rows = new ArrayList<>();
		for (Transaction tx : txns) {
			if (Boolean.TRUE.equals(tx.deleted())) continue;
			String d = tx.date() != null ? tx.date() : "";
			if (d.compareTo(start) < 0 || d.compareTo(end) > 0) continue;

			if (clearedFilter != null) {
				boolean isCleared = "cleared".equals(tx.cleared()) || "reconciled".equals(tx.cleared());
				if (clearedFilter != isCleared) continue;
			}
			if (approvedFilter != null) {
				boolean isApproved = Boolean.TRUE.equals(tx.approved());
				if (approvedFilter != isApproved) continue;
			}

			List<Subtransaction> subs = tx.subtransactions();
			if (expandSplits && subs != null && !subs.isEmpty() && "Split".equals(tx.categoryName())) {
				for (Subtransaction sub : subs) {
					if (Boolean.TRUE.equals(sub.deleted())) continue;
					long amtMu = sub.amount() != null ? sub.amount() : 0L;
					Map<String, Object> r = new LinkedHashMap<>();
					r.put("date", d);
					r.put("amount", Math.round(amtMu / 10.0) / 100.0);
					r.put("amount_milliunits", amtMu);
					r.put("payee_name", tx.payeeName());
					r.put("category_name", sub.categoryName());
					r.put("account_name", tx.accountName());
					r.put("memo", sub.memo() != null ? sub.memo() : tx.memo());
					String cleared = tx.cleared() != null ? tx.cleared() : "";
					r.put("cleared", "cleared".equals(cleared) || "reconciled".equals(cleared));
					r.put("cleared_status", cleared);
					r.put("approved", Boolean.TRUE.equals(tx.approved()));
					r.put("is_subtransaction", true);
					rows.add(r);
				}
			} else {
				long amtMu = tx.amount() != null ? tx.amount() : 0L;
				Map<String, Object> r = new LinkedHashMap<>();
				r.put("date", d);
				r.put("amount", Math.round(amtMu / 10.0) / 100.0);
				r.put("amount_milliunits", amtMu);
				r.put("payee_name", tx.payeeName());
				r.put("category_name", tx.categoryName());
				r.put("account_name", tx.accountName());
				r.put("memo", tx.memo());
				String cleared = tx.cleared() != null ? tx.cleared() : "";
				r.put("cleared", "cleared".equals(cleared) || "reconciled".equals(cleared));
				r.put("cleared_status", cleared);
				r.put("approved", Boolean.TRUE.equals(tx.approved()));
				r.put("is_subtransaction", false);
				rows.add(r);
			}
		}
		return rows;
	}

	private void writeCsv(Path path, List<String> columns, List<Map<String, Object>> rows) throws IOException {
		try (var writer = Files.newBufferedWriter(path)) {
			writer.write(String.join(",", columns) + "\r\n");
			for (Map<String, Object> row : rows) {
				List<String> serialized = new ArrayList<>();
				for (String col : columns) {
					Object v = row.get(col);
					if (v == null) {
						serialized.add("");
					} else if (v instanceof Boolean) {
						serialized.add((Boolean) v ? "true" : "false");
					} else {
						String str = String.valueOf(v);
						if (str.contains(",") || str.contains("\"") || str.contains("\n") || str.contains("\r")) {
							serialized.add("\"" + str.replace("\"", "\"\"") + "\"");
						} else {
							serialized.add(str);
						}
					}
				}
				writer.write(String.join(",", serialized) + "\r\n");
			}
		}
	}

	@Tool(description = "Export transactions in a date range to a CSV or JSON file on disk. Use for charting and bulk analysis. Returns metadata only. expand_splits unpacks subtransactions into rows. fields overrides columns. cleared (true = cleared or reconciled only, false = uncleared only) and approved (true = approved only, false = needs-approval only) filter the exported rows.")
	public Object exportTransactions(
			@ToolParam(description = "ISO YYYY-MM-DD range (inclusive). Required.", required = true) String startDate,
			@ToolParam(description = "ISO YYYY-MM-DD range (inclusive). Required.", required = true) String endDate,
			@ToolParam(description = "UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.", required = false) String budgetId,
			@ToolParam(description = "UUID or name substring; routes to account endpoint.", required = false) String account,
			@ToolParam(description = "UUID or name substring; routes to category endpoint.", required = false) String category,
			@ToolParam(description = "true = cleared or reconciled only; false = uncleared only; omit for all", required = false) Boolean cleared,
			@ToolParam(description = "true = approved only; false = needs-approval only; omit for all", required = false) Boolean approved,
			@ToolParam(description = "unpack subtransactions into individual rows.", required = false) Boolean expandSplits,
			@ToolParam(description = "optional column projection.", required = false) List<String> fields,
			@ToolParam(description = "'csv' (default) or 'json'.", required = false) String format) {

		if (format == null || format.isEmpty()) format = "csv";
		if (expandSplits == null) expandSplits = false;
		if (!format.equals("csv") && !format.equals("json")) return utils.badInput("format must be 'csv' or 'json'", "format");

		String bid = utils.resolveBudgetId(budgetId);
		if (bid == null) return utils.missingBudget();

		String start, end;
		try {
			start = utils.parseDate(startDate);
			end = utils.parseDate(endDate);
		} catch (Exception e) {
			return utils.badInput(e.getMessage(), e.getMessage().contains("start") ? "start_date" : "end_date");
		}
		if (end.compareTo(start) < 0) return utils.badInput("end_date must be >= start_date", "end_date");

		String accountId = null;
		String accountName = null;
		if (account != null && !account.isEmpty()) {
			var r = utils.resolveAccount(account, bid);
			if (r.error() != null) return r.error();
			accountId = r.id();
			accountName = r.name() != null ? r.name() : account;
		}

		String categoryId = null;
		String categoryName = null;
		if (category != null && !category.isEmpty()) {
			var r = utils.resolveCategory(category, bid);
			if (r.error() != null) return r.error();
			categoryId = r.id();
			categoryName = r.name() != null ? r.name() : category;
		}

		try {
			List<Transaction> raw;
			if (accountId != null) {
				raw = client.getAccountTransactions(bid, accountId, start);
			} else if (categoryId != null) {
				raw = client.getCategoryTransactions(bid, categoryId, start);
			} else {
				raw = client.getTransactionsSince(bid, start);
			}

			List<Map<String, Object>> rows = buildRows(raw, start, end, expandSplits, cleared, approved);
			rows.sort(Comparator.comparing(r -> (String) r.get("date")));

			boolean truncated = rows.size() > MAX_ROWS;
			if (truncated) {
				rows = rows.subList(0, MAX_ROWS);
			}

			List<String> baseCols = new ArrayList<>(DEFAULT_COLUMNS);
			if (expandSplits) baseCols.add("is_subtransaction");

			List<String> columns;
			if (fields != null && !fields.isEmpty()) {
				List<String> invalid = new ArrayList<>();
				for (String f : fields) {
					if (!baseCols.contains(f)) invalid.add(f);
				}
				if (!invalid.isEmpty()) {
					return utils.badInput("Unknown field(s): " + invalid + ". Available: " + baseCols, "fields", baseCols);
				}
				columns = new ArrayList<>(fields);
			} else {
				columns = baseCols;
			}

			Path dir = Path.of(exportDir).toAbsolutePath().normalize();
			Files.createDirectories(dir);
			String filename = buildFilename(bid, start, end, accountName, categoryName, expandSplits, format);
			Path fullPath = dir.resolve(filename).normalize();

			if (!fullPath.startsWith(dir)) {
				return utils.badInput("resolved export path escapes YNAB_EXPORT_DIR", "path");
			}

			List<Map<String, Object>> projected = new ArrayList<>();
			for (Map<String, Object> row : rows) {
				Map<String, Object> p = new LinkedHashMap<>();
				for (String c : columns) p.put(c, row.get(c));
				projected.add(p);
			}

			if ("csv".equals(format)) {
				writeCsv(fullPath, columns, projected);
			} else {
				objectMapper.writerWithDefaultPrettyPrinter().writeValue(fullPath.toFile(), projected);
			}

			Map<String, Object> result = new LinkedHashMap<>();
			result.put("path", fullPath.toString());
			result.put("format", format);
			result.put("count", rows.size());
			result.put("truncated", truncated);
			result.put("file_size_bytes", Files.size(fullPath));
			result.put("columns", columns);
			result.put("first_row_preview", projected.isEmpty() ? null : projected.get(0));
			return result;
		} catch (Exception e) {
			if (e instanceof YnabError ye) return utils.errorFrom(ye);
			return Map.of("error", Map.of("type", "InternalError", "message", e.getMessage()));
		}
	}
}
