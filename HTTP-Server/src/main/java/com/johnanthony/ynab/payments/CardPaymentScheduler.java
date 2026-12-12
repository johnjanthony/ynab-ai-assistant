package com.johnanthony.ynab.payments;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabModels.Account;
import com.johnanthony.ynab.client.YnabModels.Budget;
import com.johnanthony.ynab.client.YnabModels.SaveScheduledTransaction;
import com.johnanthony.ynab.client.YnabModels.ScheduledTransaction;
import com.johnanthony.ynab.client.YnabModels.Transaction;
import com.johnanthony.ynab.payments.CardDecision.Create;
import com.johnanthony.ynab.payments.CardDecision.Delete;
import com.johnanthony.ynab.payments.CardDecision.Ignore;
import com.johnanthony.ynab.payments.CardDecision.Leave;
import com.johnanthony.ynab.payments.CardDecision.Problem;
import com.johnanthony.ynab.payments.CardDecision.Update;
import com.johnanthony.ynab.payments.PaymentBudgets.PaymentBudget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static java.lang.Boolean.TRUE;

/**
 * Records each bank-linked credit card's expected autopay in YNAB once its statement closes: a one-time
 * scheduled transfer from the funding account, dated the due date, kept in sync with the card's cleared
 * balance until then. {@link PaymentPlanner} decides; this class reads YNAB, applies the decisions, and
 * emails John once per run when anything stopped a payment from being recorded.
 *
 * <p>It works on every budget listed in {@code ynab.card-payments.budgets} (see {@link PaymentBudgets}),
 * each paying its cards from its own funding account. Budgets are independent: a failure in one is
 * reported and the others still run. Every action and problem line starts with its budget's name.
 *
 * <p>Runs daily and once shortly after startup, so days missed while the PC was off are caught up. It
 * keeps no state: every run re-reads YNAB, and the memo on its own entries is how it finds them again.
 * Writes are never retried; a failed write is reported and the next run decides afresh.
 */
@Component
@Profile("http")
@ConditionalOnProperty(name = "ynab.card-payments.enabled", havingValue = "true")
public class CardPaymentScheduler {

	private static final Logger LOG = LoggerFactory.getLogger(CardPaymentScheduler.class);

	/** Enough history to cover every transaction dated after the most recent close. */
	private static final int HISTORY_DAYS = 75;

	public record RunReport(List<String> actions, List<String> problems) {}

	private final YnabClient client;
	private final AlertMailer mailer;
	private final Clock clock;
	private final TaskScheduler taskScheduler;
	private final String budgets;
	private final boolean dryRun;
	private final boolean emailChanges;
	private final PaymentPlanner planner = new PaymentPlanner();

	public CardPaymentScheduler(YnabClient client,
	                            AlertMailer mailer,
	                            Clock clock,
	                            TaskScheduler taskScheduler,
	                            @Value("${ynab.card-payments.budgets:}") String budgets,
	                            @Value("${ynab.card-payments.dry-run:true}") boolean dryRun,
	                            @Value("${ynab.card-payments.alert.on-changes:false}") boolean emailChanges) {
		this.client = client;
		this.mailer = mailer;
		this.clock = clock;
		this.taskScheduler = taskScheduler;
		this.budgets = budgets;
		this.dryRun = dryRun;
		this.emailChanges = emailChanges;
	}

	@Scheduled(cron = "${ynab.card-payments.cron:0 0 6 * * *}")
	void scheduledRun() {
		runOnce();
	}

	@EventListener(ApplicationReadyEvent.class)
	void onStartup() {
		taskScheduler.schedule(this::runOnce, clock.instant().plusSeconds(30));
	}

	public synchronized RunReport runOnce() {
		List<String> actions = new ArrayList<>();
		List<String> problems = new ArrayList<>();
		// Every run, so a broken alert setup is reported even on a run with nothing else wrong.
		List<String> mailProblems = mailer.configurationProblems();
		problems.addAll(mailProblems);

		syncBudgets(actions, problems);

		RunReport report = new RunReport(List.copyOf(actions), List.copyOf(problems));
		actions.forEach(a -> LOG.info("Card payments: {}", a));
		LOG.info("Card payments{}: {} action(s), {} problem(s)", dryRun ? " [dry run]" : "", actions.size(), problems.size());
		problems.forEach(p -> LOG.warn("Card payments problem: {}", p));
		emailReport(report, mailProblems);
		return report;
	}

	private void syncBudgets(List<String> actions, List<String> problems) {
		PaymentBudgets parsed = PaymentBudgets.parse(budgets);
		problems.addAll(parsed.problems());
		if (parsed.budgets().isEmpty()) return;

		Optional<Map<String, String>> names = budgetNames();
		for (PaymentBudget budget : parsed.budgets()) {
			if (names.isPresent() && !names.get().containsKey(budget.budgetId())) {
				problems.add(budget.budgetId() + ": not a budget the YNAB token can see, so its cards were skipped");
				continue;
			}
			String label = names.map(n -> n.get(budget.budgetId())).orElse(budget.budgetId());
			List<String> budgetActions = new ArrayList<>();
			List<String> budgetProblems = new ArrayList<>();
			try {
				syncCards(budget.budgetId(), budget.fundingAccount(), budgetActions, budgetProblems);
			} catch (Exception e) {
				budgetProblems.add("YNAB card payment run failed: " + e.getMessage());
			}
			budgetActions.forEach(a -> actions.add(label + ": " + a));
			budgetProblems.forEach(p -> problems.add(label + ": " + p));
		}
	}

	/**
	 * Budget names by ID, to label each budget's lines and catch an ID the token cannot see. Empty when
	 * the list cannot be read: the IDs then stand in for names, and each budget's own reads report the failure.
	 */
	private Optional<Map<String, String>> budgetNames() {
		try {
			return Optional.of(client.getBudgets().stream().collect(Collectors.toMap(Budget::id, Budget::name, (a, b) -> a)));
		} catch (Exception e) {
			LOG.warn("Card payments: could not read the budget list, so budget IDs stand in for names: {}", e.getMessage());
			return Optional.empty();
		}
	}

	private void syncCards(String budgetId, String fundingAccount, List<String> actions, List<String> problems) {
		Optional<String> fundingProblem = EnvValues.problem("the funding account", fundingAccount);
		if (fundingProblem.isPresent()) {
			problems.add(fundingProblem.get());
			return;
		}

		client.clearBudgetCache(budgetId);
		List<Account> accounts = client.getAccounts(budgetId);

		String wanted = fundingAccount.trim();
		Optional<Account> funding = accounts.stream().filter(CardPaymentScheduler::isOpen).filter(a -> wanted.equals(a.id())).findFirst()
				.or(() -> accounts.stream().filter(CardPaymentScheduler::isOpen).filter(a -> a.name() != null && wanted.equals(a.name().trim())).findFirst());
		if (funding.isEmpty()) {
			problems.add("The funding account '" + wanted + "' is not an open account in the budget, so no card payments were recorded");
			return;
		}
		if (funding.get().transferPayeeId() == null) {
			problems.add("The funding account '" + wanted + "' has no transfer payee, so no card payments were recorded");
			return;
		}

		List<ScheduledTransaction> scheduled = client.getScheduledTransactions(budgetId);
		LocalDate today = LocalDate.now(clock);
		for (Account card : accounts) {
			if (!isOpen(card) || !"creditCard".equals(card.type())) continue;
			try {
				List<Transaction> transactions = client.getAccountTransactions(budgetId, card.id(), today.minusDays(HISTORY_DAYS).toString());
				apply(budgetId, card, funding.get(), planner.plan(card, today, transactions, scheduled), actions, problems);
			} catch (Exception e) {
				problems.add(card.name() + ": " + e.getMessage());
			}
		}
	}

	private void apply(String budgetId, Account card, Account funding, CardDecision decision, List<String> actions, List<String> problems) {
		switch (decision) {
			case Create c -> {
				if (!dryRun) client.createScheduledTransaction(budgetId, payment(card, funding, c.cycle(), c.amount()));
				record("create", "created", card.name() + " payment of " + PaymentMemo.dollars(c.amount()) + " due " + c.cycle().due()
						+ " (statement closed " + c.cycle().close() + ")", actions);
			}
			case Update u -> {
				if (!dryRun) client.updateScheduledTransaction(budgetId, u.scheduledTransactionId(), payment(card, funding, u.cycle(), u.amount()));
				record("update", "updated", card.name() + " payment to " + PaymentMemo.dollars(u.amount()) + " due " + u.cycle().due()
						+ " (statement closed " + u.cycle().close() + ")", actions);
			}
			case Delete d -> {
				if (!dryRun) client.deleteScheduledTransaction(budgetId, d.scheduledTransactionId());
				record("delete", "deleted", card.name() + " payment, as nothing is owed any more", actions);
			}
			case Problem p -> problems.add(p.message());
			case Leave l -> LOG.debug("Card payments: {} left alone: {}", card.name(), l.reason());
			case Ignore i -> LOG.debug("Card payments: {} ignored", card.name());
		}
	}

	private void record(String verb, String pastTense, String what, List<String> actions) {
		actions.add(dryRun ? "[dry run] would " + verb + " " + what : pastTense + " " + what);
	}

	/** A one-time transfer into the card from the funding account, the shape YNAB's "Record Payment" makes. */
	private static SaveScheduledTransaction payment(Account card, Account funding, StatementCycle cycle, long amount) {
		return new SaveScheduledTransaction(card.id(), cycle.due().toString(), amount, funding.transferPayeeId(), PaymentMemo.format(cycle.close(), amount), "never");
	}

	/**
	 * At most one email per run: its problems, plus, with change emails on, what it recorded. A dry run
	 * records nothing, so it only ever emails problems.
	 */
	private void emailReport(RunReport report, List<String> mailProblems) {
		List<String> changes = emailChanges && !dryRun ? report.actions() : List.of();
		List<String> problems = report.problems();
		if (changes.isEmpty() && problems.isEmpty()) return;
		if (!mailProblems.isEmpty()) {
			LOG.error("Card payment report could not be emailed ({}): changes {}, problems {}", String.join("; ", mailProblems), changes, problems);
			return;
		}
		List<String> counts = new ArrayList<>();
		if (!changes.isEmpty()) counts.add(changes.size() + " change(s)");
		if (!problems.isEmpty()) counts.add(problems.size() + " problem(s)");
		String subject = (dryRun ? "[dry run] " : "") + "YNAB card payments: " + String.join(", ", counts);
		String body = changes.isEmpty() || problems.isEmpty()
				? String.join("\n", changes.isEmpty() ? problems : changes)
				: "Changes:\n" + String.join("\n", changes) + "\n\nProblems:\n" + String.join("\n", problems);
		try {
			mailer.send(subject, body);
		} catch (Exception e) {
			LOG.error("Card payment report could not be emailed ({}): changes {}, problems {}", e.getMessage(), changes, problems);
		}
	}

	private static boolean isOpen(Account account) {
		return !TRUE.equals(account.closed()) && !TRUE.equals(account.deleted());
	}
}
