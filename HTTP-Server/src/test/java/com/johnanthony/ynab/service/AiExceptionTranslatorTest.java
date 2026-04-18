package com.johnanthony.ynab.service;

import com.johnanthony.ynab.service.exception.AiQuotaExceededException;
import com.johnanthony.ynab.service.exception.AiServiceException;
import com.johnanthony.ynab.service.exception.InvalidApiKeyException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AiExceptionTranslatorTest {

	@Test
	@DisplayName("429 in deepest message → AiQuotaExceededException (preserves original as cause)")
	void translates429ToQuotaExceeded() {
		RuntimeException original = new RuntimeException("HTTP 429 Too Many Requests");

		RuntimeException translated = AiExceptionTranslator.translate(original);

		assertThat(translated).isInstanceOf(AiQuotaExceededException.class);
		assertThat(translated.getCause()).isSameAs(original);
		assertThat(translated.getMessage()).contains("429");
	}

	@Test
	@DisplayName("'quota exceeded' (no status code) → AiQuotaExceededException — lexical match, not just status")
	void translatesQuotaPhraseToQuotaExceeded() {
		RuntimeException translated = AiExceptionTranslator.translate(new RuntimeException("Daily quota exceeded for model gemini-2.5-flash"));
		assertThat(translated).isInstanceOf(AiQuotaExceededException.class);
	}

	@Test
	@DisplayName("'rate limit' phrasing → AiQuotaExceededException")
	void translatesRateLimitPhraseToQuotaExceeded() {
		RuntimeException translated = AiExceptionTranslator.translate(new RuntimeException("rate limit exceeded"));
		assertThat(translated).isInstanceOf(AiQuotaExceededException.class);
	}

	@Test
	@DisplayName("400 + 'API key' → InvalidApiKeyException (the canonical invalid-key signature)")
	void translates400WithApiKeyToInvalidApiKey() {
		RuntimeException translated = AiExceptionTranslator.translate(new RuntimeException("HTTP 400: invalid API key provided"));
		assertThat(translated).isInstanceOf(InvalidApiKeyException.class);
	}

	@Test
	@DisplayName("401 + 'API key' → InvalidApiKeyException")
	void translates401WithApiKeyToInvalidApiKey() {
		RuntimeException translated = AiExceptionTranslator.translate(new RuntimeException("401 Unauthorized: API key missing"));
		assertThat(translated).isInstanceOf(InvalidApiKeyException.class);
	}

	@Test
	@DisplayName("400 WITHOUT 'API key' does NOT match InvalidApiKey — falls through to generic AiServiceException")
	void translates400WithoutApiKeyPhraseToGeneric() {
		RuntimeException translated = AiExceptionTranslator.translate(new RuntimeException("HTTP 400: malformed request body"));
		assertThat(translated).isInstanceOf(AiServiceException.class);
		assertThat(translated).isNotInstanceOf(InvalidApiKeyException.class);
		assertThat(translated).isNotInstanceOf(AiQuotaExceededException.class);
	}

	@Test
	@DisplayName("Unclassified runtime errors → generic AiServiceException (not passed through raw)")
	void translatesUnclassifiedToAiServiceException() {
		RuntimeException translated = AiExceptionTranslator.translate(new RuntimeException("something random"));
		assertThat(translated).isInstanceOf(AiServiceException.class);
		assertThat(translated).isNotInstanceOf(InvalidApiKeyException.class);
		assertThat(translated).isNotInstanceOf(AiQuotaExceededException.class);
	}

	@Test
	@DisplayName("Deepest message wins: a 429 buried in the cause chain still triggers AiQuotaExceededException")
	void walksCauseChainForDeepestMessage() {
		Throwable root = new RuntimeException("HTTP 429 inner");
		Throwable middle = new RuntimeException("middle wrapper", root);
		RuntimeException outer = new RuntimeException("generic outer", middle);

		RuntimeException translated = AiExceptionTranslator.translate(outer);

		assertThat(translated).isInstanceOf(AiQuotaExceededException.class);
	}

	@Test
	@DisplayName("Exception with no message at any level is returned unchanged (nothing to classify on)")
	void returnsOriginalWhenAllMessagesNull() {
		RuntimeException original = new RuntimeException((String) null);
		RuntimeException translated = AiExceptionTranslator.translate(original);
		assertThat(translated).isSameAs(original);
	}
}
