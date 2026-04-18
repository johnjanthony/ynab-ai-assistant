package com.johnanthony.ynab.controller;

import com.johnanthony.ynab.service.exception.AiQuotaExceededException;
import com.johnanthony.ynab.service.exception.AiServiceException;
import com.johnanthony.ynab.service.exception.InvalidApiKeyException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

import static org.assertj.core.api.Assertions.assertThat;

class ChatExceptionHandlerTest {

	private final ChatExceptionHandler handler = new ChatExceptionHandler();

	@Test
	@DisplayName("AiQuotaExceededException maps to HTTP 429 ProblemDetail with quota-specific title and type URI")
	void quotaExceededMapsTo429() {
		ProblemDetail pd = handler.handleQuotaExceeded(new AiQuotaExceededException("quota hit"));

		assertThat(pd.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
		assertThat(pd.getTitle()).isEqualTo("AI API Quota Exceeded");
		assertThat(pd.getDetail()).isEqualTo("quota hit");
		assertThat(pd.getType().toString()).contains("ai-quota-exceeded");
	}

	@Test
	@DisplayName("InvalidApiKeyException maps to HTTP 401 ProblemDetail with invalid-key title and type URI")
	void invalidApiKeyMapsTo401() {
		ProblemDetail pd = handler.handleInvalidApiKey(new InvalidApiKeyException("bad key"));

		assertThat(pd.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
		assertThat(pd.getTitle()).isEqualTo("Invalid AI API Key");
		assertThat(pd.getDetail()).isEqualTo("bad key");
		assertThat(pd.getType().toString()).contains("invalid-api-key");
	}

	@Test
	@DisplayName("Generic AiServiceException maps to HTTP 502 ProblemDetail — upstream AI fault, not local")
	void aiServiceExceptionMapsTo502() {
		ProblemDetail pd = handler.handleAiService(new AiServiceException("upstream exploded"));

		assertThat(pd.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY.value());
		assertThat(pd.getTitle()).isEqualTo("AI Service Error");
		assertThat(pd.getDetail()).isEqualTo("upstream exploded");
		assertThat(pd.getType().toString()).contains("ai-service");
	}

	@Test
	@DisplayName("Any other Exception falls through to HTTP 500 ProblemDetail — generic server error")
	void unclassifiedExceptionMapsTo500() {
		ProblemDetail pd = handler.handleGeneric(new RuntimeException("something else"));

		assertThat(pd.getStatus()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
		assertThat(pd.getTitle()).isEqualTo("Server Error");
		assertThat(pd.getDetail()).isEqualTo("something else");
		assertThat(pd.getType().toString()).contains("internal");
	}
}
