package com.johnanthony.ynab.service;

import com.johnanthony.ynab.model.ChatRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ChatPromptParamsTest {

	private static ChatRequest request(Map<String, String> context) {
		ChatRequest r = new ChatRequest();
		r.setMessage("hi");
		r.setContext(context);
		return r;
	}

	@Test
	@DisplayName("null request → default params ('last-used' / 'unknown') — defensive, not an expected caller path")
	void nullRequestYieldsDefaults() {
		ChatPromptParams params = ChatPromptParams.from(null);
		assertThat(params.budgetId()).isEqualTo("last-used");
		assertThat(params.currentPage()).isEqualTo("unknown");
	}

	@Test
	@DisplayName("null context → default params — extension may not populate context on cold start")
	void nullContextYieldsDefaults() {
		ChatPromptParams params = ChatPromptParams.from(request(null));
		assertThat(params.budgetId()).isEqualTo("last-used");
		assertThat(params.currentPage()).isEqualTo("unknown");
	}

	@Test
	@DisplayName("empty context → default params")
	void emptyContextYieldsDefaults() {
		ChatPromptParams params = ChatPromptParams.from(request(new HashMap<>()));
		assertThat(params.budgetId()).isEqualTo("last-used");
		assertThat(params.currentPage()).isEqualTo("unknown");
	}

	@Test
	@DisplayName("both keys present → both flow through to the prompt unchanged")
	void bothKeysPresent() {
		ChatPromptParams params = ChatPromptParams.from(request(Map.of(
				"budgetId", "b-abc-123",
				"currentPage", "transactions")));
		assertThat(params.budgetId()).isEqualTo("b-abc-123");
		assertThat(params.currentPage()).isEqualTo("transactions");
	}

	@Test
	@DisplayName("only budgetId present → currentPage falls back to default independently")
	void onlyBudgetIdPresent() {
		ChatPromptParams params = ChatPromptParams.from(request(Map.of("budgetId", "b-xyz")));
		assertThat(params.budgetId()).isEqualTo("b-xyz");
		assertThat(params.currentPage()).isEqualTo("unknown");
	}

	@Test
	@DisplayName("only currentPage present → budgetId falls back to default independently")
	void onlyCurrentPagePresent() {
		ChatPromptParams params = ChatPromptParams.from(request(Map.of("currentPage", "accounts")));
		assertThat(params.budgetId()).isEqualTo("last-used");
		assertThat(params.currentPage()).isEqualTo("accounts");
	}

	@Test
	@DisplayName("unrelated context keys are ignored — neither gets substituted for our expected names")
	void unrelatedKeysIgnored() {
		ChatPromptParams params = ChatPromptParams.from(request(Map.of("budget_id", "snake-case", "page", "wrong-key")));
		assertThat(params.budgetId()).isEqualTo("last-used");
		assertThat(params.currentPage()).isEqualTo("unknown");
	}
}
