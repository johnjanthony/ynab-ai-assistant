package com.johnanthony.ynab.service.exception;

/**
 * Raised when the upstream AI provider (Gemini) rejects a request because the
 * configured API key has hit its rate or quota limits. Mapped to HTTP 429 by
 * ChatExceptionHandler.
 */
public class AiQuotaExceededException extends AiServiceException {

	public AiQuotaExceededException(String message) {
		super(message);
	}

	public AiQuotaExceededException(String message, Throwable cause) {
		super(message, cause);
	}
}
