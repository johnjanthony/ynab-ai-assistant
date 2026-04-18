package com.johnanthony.ynab.service.exception;

/**
 * Base for exceptions originating in the AI layer (ChatService and the
 * underlying Spring AI / Gemini integration). ChatService catches Spring AI's
 * opaque RuntimeExceptions and translates them into subclasses of this type
 * so that ChatExceptionHandler can map each to a distinct ProblemDetail
 * response without string-matching in the controller.
 */
public class AiServiceException extends RuntimeException {

	public AiServiceException(String message) {
		super(message);
	}

	public AiServiceException(String message, Throwable cause) {
		super(message, cause);
	}
}
