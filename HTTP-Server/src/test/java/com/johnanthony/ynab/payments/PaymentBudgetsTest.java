package com.johnanthony.ynab.payments;

import com.johnanthony.ynab.payments.PaymentBudgets.PaymentBudget;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentBudgetsTest {

	@Test
	@DisplayName("each entry is a budget ID and the funding account its cards are paid from")
	void parsesEntries() {
		PaymentBudgets parsed = PaymentBudgets.parse("b1=Test Checking; b2 = Other – 9600");

		assertThat(parsed.budgets()).containsExactly(new PaymentBudget("b1", "Test Checking"), new PaymentBudget("b2", "Other – 9600"));
		assertThat(parsed.problems()).isEmpty();
	}

	@Test
	@DisplayName("a malformed entry is a problem, and the usable entries are still returned")
	void malformedEntryIsAProblemOthersStillUsable() {
		PaymentBudgets parsed = PaymentBudgets.parse("b1=Test Checking;no funding here;b2=;=Orphan Checking;");

		assertThat(parsed.budgets()).containsExactly(new PaymentBudget("b1", "Test Checking"));
		assertThat(parsed.problems()).hasSize(3).allSatisfy(p -> assertThat(p).contains(PaymentBudgets.SETTING));
		assertThat(parsed.problems().get(0)).contains("no funding here");
	}

	@Test
	@DisplayName("an unset setting is a problem")
	void blankIsAProblem() {
		PaymentBudgets parsed = PaymentBudgets.parse("  ");

		assertThat(parsed.budgets()).isEmpty();
		assertThat(parsed.problems()).singleElement().asString().contains("is not set");
	}

	@Test
	@DisplayName("a setting left as a %VAR% placeholder is a problem with the Machine scope fix")
	void unexpandedPlaceholderIsAProblem() {
		PaymentBudgets parsed = PaymentBudgets.parse("%CARD_PAYMENTS_BUDGETS%");

		assertThat(parsed.budgets()).isEmpty();
		assertThat(parsed.problems()).singleElement().asString().contains("Machine scope");
	}
}
