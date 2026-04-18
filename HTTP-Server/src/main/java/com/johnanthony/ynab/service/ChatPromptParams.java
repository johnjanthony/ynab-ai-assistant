package com.johnanthony.ynab.service;

import com.johnanthony.ynab.model.ChatRequest;

/**
 * Parameters threaded into the system prompt template ({@code {budgetId}},
 * {@code {currentPage}}). Extracted as a value type so the derivation logic
 * is unit-testable without mocking Spring AI's ChatClient fluent chain —
 * every rule (null context, missing key, override) lives in
 * {@link #from(ChatRequest)} and nowhere else.
 *
 * Defaults mirror the YNAB API's sentinel vocabulary: "last-used" selects
 * the user's most recently viewed budget; "unknown" is a neutral page
 * marker that the LLM will ignore.
 */
public record ChatPromptParams(String budgetId, String currentPage) {

	static final String DEFAULT_BUDGET_ID = "last-used";
	static final String DEFAULT_CURRENT_PAGE = "unknown";

	public static ChatPromptParams from(ChatRequest request) {
		if (request == null || request.getContext() == null) {
			return new ChatPromptParams(DEFAULT_BUDGET_ID, DEFAULT_CURRENT_PAGE);
		}
		return new ChatPromptParams(
				request.getContext().getOrDefault("budgetId", DEFAULT_BUDGET_ID),
				request.getContext().getOrDefault("currentPage", DEFAULT_CURRENT_PAGE));
	}
}
