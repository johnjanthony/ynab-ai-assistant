package com.johnanthony.ynab.service;

import com.johnanthony.ynab.service.exception.AiQuotaExceededException;
import com.johnanthony.ynab.service.exception.AiServiceException;
import com.johnanthony.ynab.service.exception.InvalidApiKeyException;

/**
 * Translates opaque Spring AI / upstream HTTP RuntimeExceptions into typed
 * {@link AiServiceException} subclasses so ChatExceptionHandler can map each
 * to a distinct ProblemDetail without string-matching in the controller or
 * advice. String-matching is deliberately confined to this one class.
 */
final class AiExceptionTranslator {

	private AiExceptionTranslator() {}

	static RuntimeException translate(RuntimeException original) {
		String deepest = deepestMessage(original);
		if (deepest == null) return original;

		String lower = deepest.toLowerCase();
		if (deepest.contains("429") || lower.contains("quota") || lower.contains("rate limit")) {
			return new AiQuotaExceededException("AI API quota or rate limit exceeded: " + deepest, original);
		}
		boolean statusSuggestsAuth = deepest.contains("400") || deepest.contains("401") || deepest.contains("403");
		if (statusSuggestsAuth && lower.contains("api key")) {
			return new InvalidApiKeyException("The configured AI API key is invalid or missing: " + deepest, original);
		}
		return new AiServiceException("AI service error: " + deepest, original);
	}

	private static String deepestMessage(Throwable t) {
		String message = t.getMessage();
		Throwable cause = t.getCause();
		while (cause != null) {
			if (cause.getMessage() != null) message = cause.getMessage();
			cause = cause.getCause();
		}
		return message;
	}
}
