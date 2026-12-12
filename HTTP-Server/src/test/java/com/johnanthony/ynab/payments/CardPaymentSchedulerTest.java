package com.johnanthony.ynab.payments;

import com.johnanthony.ynab.client.YnabClient;
import com.johnanthony.ynab.client.YnabError;
import com.johnanthony.ynab.client.YnabModels.Account;
import com.johnanthony.ynab.client.YnabModels.Budget;
import com.johnanthony.ynab.client.YnabModels.SaveScheduledTransaction;
import com.johnanthony.ynab.client.YnabModels.ScheduledTransaction;
import com.johnanthony.ynab.payments.AlertMailer.AlertMailException;
import com.johnanthony.ynab.payments.CardPaymentScheduler.RunReport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CardPaymentSchedulerTest {

	private static final String TERMS = "statement: closes 16, due 11";
	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-17T18:00:00Z"), ZoneId.of("America/Denver"));

	private final YnabClient client = mock(YnabClient.class);
	private final AlertMailer mailer = mock(AlertMailer.class);
	private final TaskScheduler taskScheduler = mock(TaskScheduler.class);

	private static Account checking() {
		return new Account("chk-1", "Test Checking", "checking", true, false, false, 5_000_000L, 5_000_000L, 0L, null, "payee-chk", true, false);
	}

	private static Account card(String id, String name, boolean inError, long clearedBalance) {
		return new Account(id, name, "creditCard", true, false, false, clearedBalance, clearedBalance, 0L, TERMS, "payee-" + id, true, inError);
	}

	private CardPaymentScheduler scheduler(String fundingAccount, boolean dryRun) {
		return scheduler(fundingAccount, dryRun, false);
	}

	private CardPaymentScheduler scheduler(String fundingAccount, boolean dryRun, boolean emailChanges) {
		return new CardPaymentScheduler(client, mailer, CLOCK, taskScheduler, "b1=" + fundingAccount, dryRun, emailChanges);
	}

	private void budgetWith(Account... accounts) {
		when(client.getAccounts("b1")).thenReturn(List.of(accounts));
	}

	private String emailBody() {
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailer).send(anyString(), body.capture());
		return body.getValue();
	}

	@BeforeEach
	void setUp() {
		when(client.getBudgets()).thenReturn(List.of(new Budget("b1", "Test Budget", null, null), new Budget("b2", "Other Budget", null, null)));
		budgetWith(checking(), card("card-1", "Test Card", false, -1_234_560));
		when(client.getScheduledTransactions("b1")).thenReturn(List.of());
		when(client.getAccountTransactions(eq("b1"), anyString(), anyString())).thenReturn(List.of());
	}

	@Test
	@DisplayName("dry run writes nothing but reports the create it would make")
	void dryRunWritesNothingButReportsTheCreate() {
		RunReport report = scheduler("Test Checking", true).runOnce();

		verify(client, never()).createScheduledTransaction(any(), any());
		assertThat(report.actions()).singleElement().asString().contains("would create");
	}

	@Test
	@DisplayName("a live run creates a one-time transfer on the card, paid from the funding account, dated the due date")
	void liveRunCreatesTransferOnCardWithFundingPayee() {
		scheduler("Test Checking", false).runOnce();

		verify(client).createScheduledTransaction("b1", new SaveScheduledTransaction(
				"card-1", "2026-11-11", 1_234_560L, "payee-chk", "auto: statement closed 2026-10-16 ($1,234.56)", "never"));
	}

	@Test
	@DisplayName("a live run updates the scheduler's own entry in place when the estimate moved")
	void liveRunUpdatesOwnEntry() {
		ScheduledTransaction own = new ScheduledTransaction("st-1", "2026-11-11", "2026-11-11", "never", 1_100_000L,
				"auto: statement closed 2026-10-16 ($1,100.00)", "card-1", null, "payee-chk", null, null, null, "chk-1", false, List.of());
		when(client.getScheduledTransactions("b1")).thenReturn(List.of(own));

		scheduler("chk-1", false).runOnce();

		verify(client).updateScheduledTransaction("b1", "st-1", new SaveScheduledTransaction(
				"card-1", "2026-11-11", 1_234_560L, "payee-chk", "auto: statement closed 2026-10-16 ($1,234.56)", "never"));
	}

	@Test
	@DisplayName("a live run deletes the scheduler's own entry once nothing is owed")
	void liveRunDeletesOwnEntryWhenNothingOwed() {
		budgetWith(checking(), card("card-1", "Test Card", false, 0));
		ScheduledTransaction own = new ScheduledTransaction("st-1", "2026-11-11", "2026-11-11", "never", 1_100_000L,
				"auto: statement closed 2026-10-16 ($1,100.00)", "card-1", null, "payee-chk", null, null, null, "chk-1", false, List.of());
		when(client.getScheduledTransactions("b1")).thenReturn(List.of(own));

		scheduler("Test Checking", false).runOnce();

		verify(client).deleteScheduledTransaction("b1", "st-1");
	}

	@Test
	@DisplayName("the budget cache is cleared before anything is read, so decisions use fresh data")
	void cacheIsClearedBeforeReading() {
		scheduler("Test Checking", true).runOnce();

		InOrder order = inOrder(client);
		order.verify(client).clearBudgetCache("b1");
		order.verify(client).getAccounts("b1");
	}

	@Test
	@DisplayName("problems from several cards go out in one email")
	void problemsFromSeveralCardsGoOutInOneEmail() {
		budgetWith(checking(), card("card-a", "Card A", true, -100_000), card("card-b", "Card B", true, -200_000));

		scheduler("Test Checking", true).runOnce();

		assertThat(emailBody()).contains("Card A").contains("Card B");
	}

	@Test
	@DisplayName("one card failing does not stop the others, and its failure is emailed")
	void oneCardFailingDoesNotStopTheOthers() {
		budgetWith(checking(), card("card-a", "Card A", false, -100_000), card("card-b", "Card B", false, -200_000));
		when(client.getAccountTransactions(eq("b1"), eq("card-a"), anyString())).thenThrow(new YnabError.UpstreamError("boom"));

		scheduler("Test Checking", false).runOnce();

		verify(client).createScheduledTransaction(eq("b1"), any(SaveScheduledTransaction.class));
		assertThat(emailBody()).contains("Card A").contains("boom");
	}

	@Test
	@DisplayName("a funding account that matches nothing writes nothing and is emailed")
	void unknownFundingAccountIsAProblem() {
		scheduler("Nope", false).runOnce();

		verify(client, never()).createScheduledTransaction(any(), any());
		verify(client, never()).updateScheduledTransaction(any(), any(), any());
		verify(client, never()).deleteScheduledTransaction(any(), any());
		assertThat(emailBody()).contains("funding account");
	}

	@Test
	@DisplayName("a funding account left as a %VAR% placeholder is emailed with the Machine scope fix")
	void unexpandedFundingPlaceholderIsAProblem() {
		scheduler("%CARD_PAYMENTS_FUNDING_ACCOUNT%", false).runOnce();

		verify(client, never()).createScheduledTransaction(any(), any());
		assertThat(emailBody()).contains("Machine scope");
	}

	@Test
	@DisplayName("a YNAB failure before any card is reached is a problem, not a silent miss")
	void ynabFailureIsAProblem() {
		when(client.getAccounts("b1")).thenThrow(new YnabError.InvalidTokenError("YNAB rejected the token: expired"));

		RunReport report = scheduler("Test Checking", false).runOnce();

		assertThat(report.problems()).singleElement().asString().contains("expired");
		assertThat(emailBody()).contains("expired");
	}

	@Test
	@DisplayName("a failed email is logged, never thrown out of the run")
	void mailFailureIsLoggedNotThrown() {
		budgetWith(checking(), card("card-1", "Test Card", true, -1_234_560));
		doThrow(new AlertMailException("HTTP 500")).when(mailer).send(anyString(), anyString());

		RunReport report = scheduler("Test Checking", false).runOnce();

		assertThat(report.problems()).hasSize(1);
	}

	@Test
	@DisplayName("with change emails on, a live run emails what it recorded")
	void changeEmailListsWhatWasRecorded() {
		scheduler("Test Checking", false, true).runOnce();

		ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailer).send(subject.capture(), body.capture());
		assertThat(subject.getValue()).isEqualTo("YNAB card payments: 1 change(s)");
		assertThat(body.getValue()).contains("created Test Card payment of $1,234.56 due 2026-11-11");
	}

	@Test
	@DisplayName("a dry run records nothing, so change emails stay silent")
	void dryRunSendsNoChangeEmail() {
		scheduler("Test Checking", true, true).runOnce();

		verify(mailer, never()).send(any(), any());
	}

	@Test
	@DisplayName("changes and problems from one run share one email, counted in the subject")
	void changesAndProblemsShareOneEmail() {
		budgetWith(checking(), card("card-1", "Test Card", false, -1_234_560), card("card-2", "Broken Card", true, -500_000));

		scheduler("Test Checking", false, true).runOnce();

		ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
		verify(mailer).send(subject.capture(), body.capture());
		assertThat(subject.getValue()).isEqualTo("YNAB card payments: 1 change(s), 1 problem(s)");
		assertThat(body.getValue()).contains("Changes:", "created Test Card payment", "Problems:", "Broken Card");
	}

	@Test
	@DisplayName("with change emails off, a run with no problems sends no email")
	void noProblemsNoEmail() {
		scheduler("Test Checking", false).runOnce();

		verify(mailer, never()).send(any(), any());
	}

	@Test
	@DisplayName("a broken alert setup is reported on every run, even with nothing else wrong")
	void mailerMisconfigurationIsReportedEveryRun() {
		when(mailer.configurationProblems()).thenReturn(List.of("ynab.card-payments.alert.to is not set"));

		RunReport report = scheduler("Test Checking", true).runOnce();

		assertThat(report.problems()).contains("ynab.card-payments.alert.to is not set");
		verify(mailer, never()).send(any(), any());
	}

	private void secondBudgetWith(Account... accounts) {
		when(client.getAccounts("b2")).thenReturn(List.of(accounts));
		when(client.getScheduledTransactions("b2")).thenReturn(List.of());
		when(client.getAccountTransactions(eq("b2"), anyString(), anyString())).thenReturn(List.of());
	}

	private static Account otherChecking() {
		return new Account("chk-2", "Other Checking", "checking", true, false, false, 5_000_000L, 5_000_000L, 0L, null, "payee-chk-2", true, false);
	}

	private CardPaymentScheduler twoBudgetScheduler(String budgets) {
		return new CardPaymentScheduler(client, mailer, CLOCK, taskScheduler, budgets, false, false);
	}

	@Test
	@DisplayName("each listed budget pays its cards from its own funding account, and its lines carry the budget's name")
	void eachBudgetUsesItsOwnFundingAccount() {
		secondBudgetWith(otherChecking(), card("card-2", "Other Card", false, -500_000));

		RunReport report = twoBudgetScheduler("b1=Test Checking; b2=Other Checking").runOnce();

		verify(client).createScheduledTransaction("b1", new SaveScheduledTransaction(
				"card-1", "2026-11-11", 1_234_560L, "payee-chk", "auto: statement closed 2026-10-16 ($1,234.56)", "never"));
		verify(client).createScheduledTransaction("b2", new SaveScheduledTransaction(
				"card-2", "2026-11-11", 500_000L, "payee-chk-2", "auto: statement closed 2026-10-16 ($500.00)", "never"));
		assertThat(report.actions()).containsExactly(
				"Test Budget: created Test Card payment of $1,234.56 due 2026-11-11 (statement closed 2026-10-16)",
				"Other Budget: created Other Card payment of $500.00 due 2026-11-11 (statement closed 2026-10-16)");
	}

	@Test
	@DisplayName("one budget failing does not stop the next, and its failure is emailed under its name")
	void oneBudgetFailingDoesNotStopTheNext() {
		when(client.getAccounts("b1")).thenThrow(new YnabError.UpstreamError("boom"));
		secondBudgetWith(otherChecking(), card("card-2", "Other Card", false, -500_000));

		RunReport report = twoBudgetScheduler("b1=Test Checking;b2=Other Checking").runOnce();

		verify(client).createScheduledTransaction(eq("b2"), any(SaveScheduledTransaction.class));
		assertThat(report.problems()).singleElement().asString().startsWith("Test Budget: ").contains("boom");
		assertThat(emailBody()).contains("Test Budget: ").contains("boom");
	}

	@Test
	@DisplayName("a budget ID the token cannot see is a problem, and the listed budgets it can see still run")
	void unknownBudgetIsAProblem() {
		RunReport report = twoBudgetScheduler("nope=Test Checking;b1=Test Checking").runOnce();

		verify(client, never()).getAccounts("nope");
		verify(client).createScheduledTransaction(eq("b1"), any(SaveScheduledTransaction.class));
		assertThat(report.problems()).singleElement().asString().startsWith("nope: ").contains("not a budget the YNAB token can see");
	}

	@Test
	@DisplayName("when the budget list cannot be read, budget IDs stand in for names and the budgets still run")
	void unreadableBudgetListFallsBackToIds() {
		when(client.getBudgets()).thenThrow(new YnabError.UpstreamError("budgets down"));

		RunReport report = scheduler("Test Checking", false).runOnce();

		verify(client).createScheduledTransaction(eq("b1"), any(SaveScheduledTransaction.class));
		assertThat(report.actions()).singleElement().asString().startsWith("b1: created Test Card payment");
	}

	@Test
	@DisplayName("startup schedules a catch-up run 30 seconds out, for days missed while the PC was off")
	void startupSchedulesACatchUpRun() {
		scheduler("Test Checking", true).onStartup();

		verify(taskScheduler).schedule(any(Runnable.class), eq(CLOCK.instant().plusSeconds(30)));
	}
}
