package com.johnanthony.ynab.service.exception;

/**
 * Raised when the upstream AI provider rejects the configured API key —
 * missing, malformed, or revoked. Mapped to HTTP 401 by
 * ChatExceptionHandler.
 */
public class InvalidApiKeyException extends AiServiceException {

	public InvalidApiKeyException(String message) {
		super(message);
	}

	public InvalidApiKeyException(String message, Throwable cause) {
		super(message, cause);
	}
}
