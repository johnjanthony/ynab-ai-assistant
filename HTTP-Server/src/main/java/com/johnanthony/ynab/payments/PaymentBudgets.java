package com.johnanthony.ynab.payments;

import java.util.ArrayList;
import java.util.List;

/**
 * The budgets the card payment scheduler works on, parsed from {@code ynab.card-payments.budgets}:
 * entries separated by {@code ;}, each {@code <budget id>=<funding account name or id>}. Only the first
 * {@code =} separates, so an account name may contain one. Unusable entries become problems and the
 * rest are still returned, so one bad entry does not stop the other budgets.
 */
record PaymentBudgets(List<PaymentBudget> budgets, List<String> problems) {

	static final String SETTING = "ynab.card-payments.budgets";

	/** One budget, and the account its cards' payments come from. */
	record PaymentBudget(String budgetId, String fundingAccount) {}

	static PaymentBudgets parse(String raw) {
		var unusable = EnvValues.problem(SETTING, raw);
		if (unusable.isPresent()) return new PaymentBudgets(List.of(), List.of(unusable.get()));

		List<PaymentBudget> budgets = new ArrayList<>();
		List<String> problems = new ArrayList<>();
		for (String entry : raw.split(";")) {
			if (entry.isBlank()) continue;
			int eq = entry.indexOf('=');
			String budgetId = eq < 0 ? "" : entry.substring(0, eq).trim();
			String funding = eq < 0 ? "" : entry.substring(eq + 1).trim();
			if (budgetId.isEmpty() || funding.isEmpty()) {
				problems.add(SETTING + " entry '" + entry.trim() + "' is not <budget id>=<funding account>, so that budget was skipped");
			} else {
				budgets.add(new PaymentBudget(budgetId, funding));
			}
		}
		return new PaymentBudgets(List.copyOf(budgets), List.copyOf(problems));
	}
}
