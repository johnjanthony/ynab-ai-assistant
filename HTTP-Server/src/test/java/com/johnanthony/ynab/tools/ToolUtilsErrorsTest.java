package com.johnanthony.ynab.tools;

import com.johnanthony.ynab.client.YnabError;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ToolUtilsErrorsTest {

	private final ToolUtils utils = new ToolUtils(null, "");

	@Test
	@DisplayName("errorFrom: InvalidTokenError maps to InvalidToken type so callers can distinguish auth failures")
	void errorFromInvalidToken() {
		Map<String, Object> out = utils.errorFrom(new YnabError.InvalidTokenError("bad token"));
		assertThat(out).isEqualTo(Map.of("error", Map.of("type", "InvalidToken", "message", "bad token")));
	}

	@Test
	@DisplayName("errorFrom: NotFoundError maps to NotFound — distinguishes missing resource from server fault")
	void errorFromNotFound() {
		Map<String, Object> out = utils.errorFrom(new YnabError.NotFoundError("no such budget"));
		assertThat(out).isEqualTo(Map.of("error", Map.of("type", "NotFound", "message", "no such budget")));
	}

	@Test
	@DisplayName("errorFrom: RateLimitError maps to RateLimit so the LLM knows to suggest retry-later")
	void errorFromRateLimit() {
		Map<String, Object> out = utils.errorFrom(new YnabError.RateLimitError("rate limited"));
		assertThat(out).isEqualTo(Map.of("error", Map.of("type", "RateLimit", "message", "rate limited")));
	}

	@Test
	@DisplayName("errorFrom: UpstreamError (and anything unrecognised) maps to UpstreamError — fault is on YNAB side")
	void errorFromUpstream() {
		Map<String, Object> out = utils.errorFrom(new YnabError.UpstreamError("500 upstream"));
		assertThat(out).isEqualTo(Map.of("error", Map.of("type", "UpstreamError", "message", "500 upstream")));
	}

	@Test
	@DisplayName("badInput helper: includes field name and candidates so the LLM can self-correct")
	void badInputWithCandidates() {
		Map<String, Object> out = utils.badInput("ambiguous account", "account", List.of("Checking", "Checking Savings"));
		Map<String, Object> inner = (Map<String, Object>) out.get("error");
		assertThat(inner).containsEntry("type", "BadInput");
		assertThat(inner).containsEntry("message", "ambiguous account");
		assertThat(inner).containsEntry("field", "account");
		assertThat(inner).containsEntry("candidates", List.of("Checking", "Checking Savings"));
	}

	@Test
	@DisplayName("errorFrom: BadInputException maps to BadInput — bubbled validation errors classify correctly without explicit catch-and-badInput at every call site")
	void errorFromBadInputExceptionMinimal() {
		Map<String, Object> out = utils.errorFrom(new BadInputException("Date must be YYYY-MM-DD, got: 04/16/2026"));
		Map<String, Object> inner = (Map<String, Object>) out.get("error");
		assertThat(inner).containsEntry("type", "BadInput");
		assertThat(inner).containsEntry("message", "Date must be YYYY-MM-DD, got: 04/16/2026");
		assertThat(inner).doesNotContainKey("field");
		assertThat(inner).doesNotContainKey("candidates");
	}

	@Test
	@DisplayName("errorFrom: BadInputException carrying field + candidates preserves both in the response — matches the shape badInput() would have produced synchronously")
	void errorFromBadInputExceptionFull() {
		BadInputException exc = new BadInputException("ambiguous account", "account", List.of("Checking", "Checking Savings"));
		Map<String, Object> out = utils.errorFrom(exc);
		Map<String, Object> inner = (Map<String, Object>) out.get("error");
		assertThat(inner).containsEntry("type", "BadInput");
		assertThat(inner).containsEntry("message", "ambiguous account");
		assertThat(inner).containsEntry("field", "account");
		assertThat(inner).containsEntry("candidates", List.of("Checking", "Checking Savings"));
	}

	@Test
	@DisplayName("parseDate throws BadInputException (not IllegalArgumentException) so bubbled validation errors route through errorFrom correctly")
	void parseDateThrowsBadInputException() {
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> utils.parseDate("04/16/2026"))
				.isInstanceOf(BadInputException.class);
	}
}
