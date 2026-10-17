package com.johnanthony.ynab.payments;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StatementTermsTest {

	@Test
	@DisplayName("a plain statement line parses to its closing and due days")
	void parsesStatementLine() {
		assertThat(StatementTerms.parse("statement: closes 22, due 16")).contains(new StatementTerms(22, 16));
	}

	@Test
	@DisplayName("the line can sit among other note text, in any case, with loose spacing")
	void parsesLineInsideOtherText() {
		assertThat(StatementTerms.parse("Was basic Example Bank\nStatement: Closes 6 , Due 4")).contains(new StatementTerms(6, 4));
	}

	@Test
	@DisplayName("a note with no statement line opts the card out")
	void noStatementLineIsEmpty() {
		assertThat(StatementTerms.parse(null)).isEmpty();
		assertThat(StatementTerms.parse("")).isEmpty();
		assertThat(StatementTerms.parse("moved from another bank May 2026")).isEmpty();
	}

	@Test
	@DisplayName("a day outside 1-31 is rejected")
	void dayOutOfRangeThrows() {
		assertThatThrownBy(() -> StatementTerms.parse("statement: closes 32, due 16"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("closes 32");
	}

	@Test
	@DisplayName("a statement line without a due day is rejected, quoting the text")
	void missingDueDayThrows() {
		assertThatThrownBy(() -> StatementTerms.parse("statement: closes 22"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("statement: closes 22");
	}

	@Test
	@DisplayName("the days in the wrong order are rejected rather than guessed")
	void wrongOrderThrows() {
		assertThatThrownBy(() -> StatementTerms.parse("statement: due 16, closes 22"))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
