package com.johnanthony.ynab.client;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.util.List;

/**
 * Typed records for the YNAB v1 API shapes actually consumed by this server.
 *
 * Snake_case JSON ↔ camelCase accessors via @JsonNaming(SnakeCaseStrategy).
 * Wrapper types (Long, Integer, Boolean) throughout so nullable API fields
 * deserialize without NPEs. Unknown properties are ignored globally via
 * spring.jackson.deserialization.fail-on-unknown-properties=false.
 *
 * Only fields this server actually reads are declared — adding usage of a
 * new field requires declaring it here first.
 */
public final class YnabModels {

	private YnabModels() {}

	// Every record here carries @JsonNaming: the YNAB API is snake_case while the shared
	// Spring Boot ObjectMapper defaults to camelCase. Single-word envelope keys (budgets,
	// accounts, transactions, month) happen to match without it, which is exactly why the
	// multi-word ones (category_groups, scheduled_transactions) silently deserialized to
	// null -> empty list. Annotate new records regardless of whether they appear to need it.
	// ---- Envelope ----

	public record YnabResponse<T>(T data) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record BudgetsData(List<Budget> budgets) {}
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record BudgetData(Budget budget) {}
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record AccountsData(List<Account> accounts) {}
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record CategoriesData(List<CategoryGroup> categoryGroups) {}
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record ScheduledTransactionsData(List<ScheduledTransaction> scheduledTransactions) {}
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record TransactionsData(List<Transaction> transactions) {}
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record MonthData(Month month) {}
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record ScheduledTransactionData(ScheduledTransaction scheduledTransaction) {}

	// ---- Request bodies ----

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record SaveScheduledTransactionWrapper(SaveScheduledTransaction scheduledTransaction) {}

	/** Body of a scheduled-transaction create or update. Null fields are left out, so YNAB keeps its defaults. */
	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record SaveScheduledTransaction(
			String accountId,
			String date,
			Long amount,
			String payeeId,
			String memo,
			String frequency
	) {}

	// ---- Domain records ----

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Budget(
			String id,
			String name,
			String lastModifiedOn,
			CurrencyFormat currencyFormat
	) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record CurrencyFormat(String isoCode) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Account(
			String id,
			String name,
			String type,
			Boolean onBudget,
			Boolean closed,
			Boolean deleted,
			Long balance,
			Long clearedBalance,
			Long unclearedBalance,
			String note,
			String transferPayeeId,
			Boolean directImportLinked,
			Boolean directImportInError
	) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record CategoryGroup(
			String id,
			String name,
			Boolean deleted,
			Boolean hidden,
			List<Category> categories
	) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Category(
			String id,
			String name,
			String categoryGroupName,
			Boolean deleted,
			Boolean hidden,
			Long budgeted,
			Long activity,
			Long balance
	) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Subtransaction(
			String id,
			Long amount,
			String memo,
			String payeeId,
			String payeeName,
			String categoryId,
			String categoryName,
			Boolean deleted
	) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Transaction(
			String id,
			String date,
			Long amount,
			String memo,
			String cleared,
			Boolean approved,
			String accountId,
			String accountName,
			String payeeId,
			String payeeName,
			String categoryId,
			String categoryName,
			String transferAccountId,
			Boolean deleted,
			List<Subtransaction> subtransactions
	) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record ScheduledSubtransaction(
			String id,
			Long amount,
			String memo,
			String payeeId,
			String payeeName,
			String categoryId,
			String categoryName,
			Boolean deleted
	) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record ScheduledTransaction(
			String id,
			String dateFirst,
			String dateNext,
			String frequency,
			Long amount,
			String memo,
			String accountId,
			String accountName,
			String payeeId,
			String payeeName,
			String categoryId,
			String categoryName,
			String transferAccountId,
			Boolean deleted,
			List<ScheduledSubtransaction> subtransactions
	) {}

	@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
	public record Month(
			String month,
			Long income,
			Long budgeted,
			Long activity,
			Long toBeBudgeted,
			Integer ageOfMoney,
			List<Category> categories
	) {}
}
