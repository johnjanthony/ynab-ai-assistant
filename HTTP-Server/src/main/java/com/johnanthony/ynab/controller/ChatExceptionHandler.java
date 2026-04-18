package com.johnanthony.ynab.controller;

import com.johnanthony.ynab.service.exception.AiQuotaExceededException;
import com.johnanthony.ynab.service.exception.AiServiceException;
import com.johnanthony.ynab.service.exception.InvalidApiKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.net.URI;

/**
 * Maps exceptions thrown from the chat endpoint onto RFC 7807 ProblemDetail
 * responses with appropriate HTTP status codes. Replaces string-matching on
 * exception messages in ChatController.
 *
 * Each @ExceptionHandler targets a distinct exception type; adding a new
 * failure mode is one new exception class + one new handler method here.
 */
@RestControllerAdvice(assignableTypes = ChatController.class)
public class ChatExceptionHandler {

	private static final URI TYPE_QUOTA_EXCEEDED = URI.create("https://ynab-ai/errors/ai-quota-exceeded");
	private static final URI TYPE_INVALID_API_KEY = URI.create("https://ynab-ai/errors/invalid-api-key");
	private static final URI TYPE_AI_SERVICE = URI.create("https://ynab-ai/errors/ai-service");
	private static final URI TYPE_INTERNAL = URI.create("https://ynab-ai/errors/internal");

	@ExceptionHandler(AiQuotaExceededException.class)
	public ProblemDetail handleQuotaExceeded(AiQuotaExceededException ex) {
		ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
		pd.setType(TYPE_QUOTA_EXCEEDED);
		pd.setTitle("AI API Quota Exceeded");
		return pd;
	}

	@ExceptionHandler(InvalidApiKeyException.class)
	public ProblemDetail handleInvalidApiKey(InvalidApiKeyException ex) {
		ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, ex.getMessage());
		pd.setType(TYPE_INVALID_API_KEY);
		pd.setTitle("Invalid AI API Key");
		return pd;
	}

	@ExceptionHandler(AiServiceException.class)
	public ProblemDetail handleAiService(AiServiceException ex) {
		ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, ex.getMessage());
		pd.setType(TYPE_AI_SERVICE);
		pd.setTitle("AI Service Error");
		return pd;
	}

	@ExceptionHandler(Exception.class)
	public ProblemDetail handleGeneric(Exception ex) {
		ProblemDetail pd = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, ex.getMessage());
		pd.setType(TYPE_INTERNAL);
		pd.setTitle("Server Error");
		return pd;
	}
}
