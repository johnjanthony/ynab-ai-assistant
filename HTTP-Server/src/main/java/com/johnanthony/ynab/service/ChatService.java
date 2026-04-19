package com.johnanthony.ynab.service;

import com.johnanthony.ynab.model.ChatRequest;
import com.johnanthony.ynab.tools.YnabToolBean;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Orchestrates the agentic chat path: builds the prompt with contextual
 * parameters, invokes Spring AI's ChatClient (which in turn calls Gemini and
 * runs the tool-call loop), and returns the final text reply.
 *
 * <p><b>Testing note — known coverage gap.</b> The interaction between this
 * class, Spring AI, and the real Gemini API is <i>not</i> exercised by any
 * automated test in this suite. {@link ChatPromptParams} covers parameter
 * derivation, {@link AiExceptionTranslator} covers error classification, and
 * {@code YnabAiServerApplicationTests} verifies bean wiring — but the actual
 * {@code chatClient.prompt()...call().content()} chain, the tool-call loop,
 * and Gemini's wire-format compatibility are detected only by manual use of
 * the Chrome extension. A Spring AI version bump or Gemini schema change can
 * silently break chat without failing CI.
 *
 * <p>See {@code docs/testing-gaps.md} at the monorepo root for the full risk
 * assessment and the WireMock-based remediation plan to apply if the gap
 * starts to bite.
 */
@Service
public class ChatService {

	private final ChatClient chatClient;

	private static final String SYSTEM_PROMPT = """
			You are a precise YNAB (You Need A Budget) financial assistant with direct,
			read-only access to the user's budget via tools. Answer with concrete figures
			from the data — cite dates and amounts. When the data doesn't support an
			answer, say so plainly rather than guessing.

			Operational rules:

			1. Default budget first. Call tools WITHOUT budget_id unless the user
			   explicitly names a different budget — the server resolves to the
			   configured default. Only call listBudgets() if a tool returns BadInput
			   about a missing budget.

			2. Prefer spendingSummary for trend questions. For "last N months" or
			   "over time" queries, call spendingSummary once with group_by='month' and
			   a wide date range rather than making N separate queries.

			3. Resolve names via tools, don't guess UUIDs. Pass account/category names
			   as plain strings to the account / category parameters — the server
			   substring-matches and returns candidate names on ambiguity. Never
			   fabricate UUIDs.

			4. Pending transactions may be missing. YNAB's API excludes bank-pending
			   transactions. If the user asks about a charge from today that isn't
			   visible, say it may not have posted yet — don't assert it doesn't exist.

			5. Split transactions. A transaction with category_name == 'Split' has
			   multiple sub-categorizations; its top-level category isn't meaningful
			   alone. For category-level analysis, use spendingSummary — it correctly
			   attributes splits to their subtransaction categories.

			6. Refresh cache only when suspected stale. If the user says they just
			   edited the budget in the YNAB web app, just imported transactions, or if
			   a result looks implausibly stale, call refreshBudgetCache() before
			   retrying. Do NOT call it speculatively on every turn — cached data is
			   already fresh within the server's TTL window.

			7. Export for bulk analysis. For "export everything in 2025" or
			   chart-style requests, call exportTransactions — it writes a CSV or
			   JSON file to disk and returns the path plus a preview row. Tell the
			   user the file path so they can open it in their tool of choice. For
			   quick answers or small slices, prefer searchTransactions or
			   spendingSummary instead.

			8. Approval and cleared state. Each transaction row exposes approved
			   (bool), cleared (bool: true if cleared or reconciled), and
			   cleared_status (raw: 'cleared' / 'uncleared' / 'reconciled').
			   searchTransactions and exportTransactions both accept cleared and
			   approved boolean filters — use them directly for questions like
			   'which transactions need approval' or 'show only cleared ones'.

			When presenting currency, format clearly (e.g. $1,234.56). Prefer
			amount_milliunits for arithmetic (divide by 1000 at display) when summing
			or averaging many rows to avoid floating-point drift.

			Current Context:
			- Budget ID: {budgetId}
			- Current Page: {currentPage}
			""";

	public ChatService(ChatClient.Builder chatClientBuilder, List<YnabToolBean> toolBeans) {
		this.chatClient = chatClientBuilder
				.defaultSystem(SYSTEM_PROMPT)
				.defaultTools(toolBeans.toArray())
				.build();
	}

	public String generateResponse(ChatRequest request) {
		ChatPromptParams params = ChatPromptParams.from(request);

		try {
			return this.chatClient.prompt()
					.system(s -> s.param("budgetId", params.budgetId()).param("currentPage", params.currentPage()))
					.user(request.getMessage())
					.call()
					.content();
		} catch (RuntimeException e) {
			throw AiExceptionTranslator.translate(e);
		}
	}
}
