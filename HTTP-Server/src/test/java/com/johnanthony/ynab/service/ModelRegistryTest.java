package com.johnanthony.ynab.service;

import com.johnanthony.ynab.tools.BadInputException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelRegistryTest {

	@Test
	@DisplayName("resolve(null) returns the configured default — no override requested")
	void resolveNullReturnsDefault() {
		ModelRegistry r = new ModelRegistry("gemini-2.5-flash", List.of("gemini-2.5-flash", "gemini-2.5-pro"));
		assertThat(r.resolve(null)).isEqualTo("gemini-2.5-flash");
	}

	@Test
	@DisplayName("resolve(blank) returns the configured default — treats empty the same as null")
	void resolveBlankReturnsDefault() {
		ModelRegistry r = new ModelRegistry("gemini-2.5-flash", List.of("gemini-2.5-flash"));
		assertThat(r.resolve("")).isEqualTo("gemini-2.5-flash");
		assertThat(r.resolve("   ")).isEqualTo("gemini-2.5-flash");
	}

	@Test
	@DisplayName("resolve returns a request value that matches the allow-list")
	void resolveAllowedPassesThrough() {
		ModelRegistry r = new ModelRegistry("gemini-2.5-flash", List.of("gemini-2.5-flash", "gemini-2.5-pro"));
		assertThat(r.resolve("gemini-2.5-pro")).isEqualTo("gemini-2.5-pro");
	}

	@Test
	@DisplayName("resolve throws BadInputException with allow-list candidates for unknown model — routes to ProblemDetail 400")
	void resolveUnknownThrowsWithCandidates() {
		ModelRegistry r = new ModelRegistry("gemini-2.5-flash", List.of("gemini-2.5-flash", "gemini-2.5-pro"));

		assertThatThrownBy(() -> r.resolve("gpt-4"))
				.isInstanceOf(BadInputException.class)
				.hasMessageContaining("gpt-4")
				.satisfies(t -> {
					BadInputException bie = (BadInputException) t;
					assertThat(bie.field()).isEqualTo("model");
					assertThat(bie.candidates()).contains("gemini-2.5-flash", "gemini-2.5-pro");
				});
	}

	@Test
	@DisplayName("The default model is always present in allowedModels() even if the allow-list omitted it")
	void defaultAutoInsertedIntoAllowList() {
		ModelRegistry r = new ModelRegistry("gemini-2.5-flash", List.of("gemini-2.5-pro"));

		assertThat(r.allowedModels()).contains("gemini-2.5-flash");
		assertThat(r.isAllowed("gemini-2.5-flash")).isTrue();
		assertThat(r.resolve("gemini-2.5-flash")).isEqualTo("gemini-2.5-flash");
	}

	@Test
	@DisplayName("When the default IS in the allow-list, it isn't duplicated — order preserved with default-first position")
	void defaultNotDuplicated() {
		ModelRegistry r = new ModelRegistry("gemini-2.5-flash", List.of("gemini-2.5-flash", "gemini-2.5-pro", "gemini-3.1-flash-lite-preview"));

		assertThat(r.allowedModels()).containsExactly("gemini-2.5-flash", "gemini-2.5-pro", "gemini-3.1-flash-lite-preview");
	}

	@Test
	@DisplayName("isAllowed honors the merged list (default auto-included)")
	void isAllowed() {
		ModelRegistry r = new ModelRegistry("gemini-2.5-flash", List.of("gemini-2.5-pro"));

		assertThat(r.isAllowed("gemini-2.5-flash")).isTrue();
		assertThat(r.isAllowed("gemini-2.5-pro")).isTrue();
		assertThat(r.isAllowed("gpt-4")).isFalse();
		assertThat(r.isAllowed(null)).isFalse();
	}

	@Test
	@DisplayName("defaultModel() returns the configured default verbatim")
	void defaultModelAccessor() {
		ModelRegistry r = new ModelRegistry("gemini-2.5-flash", List.of("gemini-2.5-flash"));
		assertThat(r.defaultModel()).isEqualTo("gemini-2.5-flash");
	}
}
