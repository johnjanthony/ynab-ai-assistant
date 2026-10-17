package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabModels.Account;
import com.johnanthony.ynab.client.YnabModels.Category;
import com.johnanthony.ynab.client.YnabModels.CategoryGroup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolUtilsResolveTest {

	private static final String UUID_A = "11111111-1111-1111-1111-111111111111";
	private static final String UUID_B = "22222222-2222-2222-2222-222222222222";

	private YnabClient client;
	private ToolUtils utils;

	@BeforeEach
	void setUp() {
		client = mock(YnabClient.class);
		utils = new ToolUtils(client, "");
	}

	private Account account(String id, String name, boolean closed, boolean deleted) {
		return new Account(id, name, null, null, closed, deleted, null, null, null, null, null, null, null);
	}

	private CategoryGroup categoryGroup(String name, boolean deleted, boolean hidden, List<Category> categories) {
		return new CategoryGroup(null, name, deleted, hidden, categories);
	}

	private Category category(String id, String name, boolean deleted, boolean hidden) {
		return new Category(id, name, null, deleted, hidden, null, null, null);
	}

	@Test
	@DisplayName("resolveAccount: UUID input is treated as already resolved and returned without fuzzy matching")
	void resolveAccountUuidPassthrough() {
		when(client.getAccounts("b1")).thenReturn(List.of());
		ToolUtils.ResolveResult r = utils.resolveAccount(UUID_A, "b1");
		assertThat(r.id()).isEqualTo(UUID_A);
		assertThat(r.error()).isNull();
	}

	@Test
	@DisplayName("resolveAccount: unique name match resolves to that account's ID")
	void resolveAccountNameUniqueMatch() {
		when(client.getAccounts("b1")).thenReturn(List.of(
				account(UUID_A, "Checking", false, false),
				account(UUID_B, "Savings", false, false)));
		ToolUtils.ResolveResult r = utils.resolveAccount("Checking", "b1");
		assertThat(r.id()).isEqualTo(UUID_A);
	}

	@Test
	@DisplayName("resolveAccount: case-insensitive substring — 'credit' finds 'Credit Card'")
	void resolveAccountCaseInsensitiveSubstring() {
		when(client.getAccounts("b1")).thenReturn(List.of(
				account(UUID_A, "Credit Card", false, false),
				account(UUID_B, "Mortgage", false, false)));
		ToolUtils.ResolveResult r = utils.resolveAccount("credit", "b1");
		assertThat(r.id()).isEqualTo(UUID_A);
	}

	@Test
	@DisplayName("resolveAccount: no match returns structured error with open accounts as candidates")
	void resolveAccountNoMatchReturnsErrorWithCandidates() {
		when(client.getAccounts("b1")).thenReturn(List.of(
				account(UUID_A, "Checking", false, false),
				account(UUID_B, "Savings", false, false)));
		ToolUtils.ResolveResult r = utils.resolveAccount("Brokerage", "b1");
		assertThat(r.id()).isNull();
		Map<String, Object> err = (Map<String, Object>) r.error().get("error");
		assertThat(err).containsEntry("type", "BadInput");
		assertThat((List<String>) err.get("candidates")).contains("Checking", "Savings");
	}

	@Test
	@DisplayName("resolveAccount: ambiguous (>1 substring match) returns error with both matches as candidates")
	void resolveAccountAmbiguousReturnsErrorWithCandidates() {
		when(client.getAccounts("b1")).thenReturn(List.of(
				account(UUID_A, "Checking", false, false),
				account(UUID_B, "Checking Savings", false, false)));
		ToolUtils.ResolveResult r = utils.resolveAccount("checking", "b1");
		assertThat(r.id()).isNull();
		Map<String, Object> err = (Map<String, Object>) r.error().get("error");
		assertThat((List<String>) err.get("candidates")).containsExactly("Checking", "Checking Savings");
	}

	@Test
	@DisplayName("resolveAccount: closed and deleted accounts are excluded from matching (only open/active eligible)")
	void resolveAccountExcludesClosedAndDeleted() {
		when(client.getAccounts("b1")).thenReturn(List.of(
				account(UUID_A, "Checking", true, false),
				account(UUID_B, "Checking", false, false)));
		ToolUtils.ResolveResult r = utils.resolveAccount("checking", "b1");
		assertThat(r.id()).isEqualTo(UUID_B);
	}

	@Test
	@DisplayName("resolveCategory: searches across all groups — caller needn't know the group")
	void resolveCategoryFlattensGroups() {
		when(client.getCategories("b1")).thenReturn(List.of(
				categoryGroup("Everyday", false, false, List.of(
						category(UUID_A, "Groceries", false, false),
						category(UUID_B, "Restaurants", false, false)))));
		ToolUtils.ResolveResult r = utils.resolveCategory("Groceries", "b1");
		assertThat(r.id()).isEqualTo(UUID_A);
	}

	@Test
	@DisplayName("resolveCategory: skips hidden groups and system groups (e.g. Credit Card Payments)")
	void resolveCategorySkipsHiddenAndSystemGroups() {
		when(client.getCategories("b1")).thenReturn(List.of(
				categoryGroup("Credit Card Payments", false, false, List.of(
						category("skip1", "Visa", false, false))),
				categoryGroup("Hidden Group", false, true, List.of(
						category("skip2", "Old", false, true))),
				categoryGroup("Everyday", false, false, List.of(
						category(UUID_A, "Visa", false, false)))));
		ToolUtils.ResolveResult r = utils.resolveCategory("Visa", "b1");
		assertThat(r.id()).isEqualTo(UUID_A);
	}
}
