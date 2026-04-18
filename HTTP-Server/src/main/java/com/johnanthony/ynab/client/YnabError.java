package com.johnanthony.ynab.client;

/**
 * Base for errors originating in the YNAB HTTP layer. {@link YnabClient}
 * translates upstream HTTP status codes into these typed subclasses so
 * callers (tool classes, ChatService) can distinguish auth failures from
 * missing-resource errors from rate limits from generic server faults
 * without parsing the response body. {@link com.johnanthony.ynab.tools.ToolUtils#errorFrom(Exception)}
 * maps each subclass to its string {@code type} marker in the tool
 * response envelope.
 *
 * <ul>
 *   <li>{@link InvalidTokenError} — HTTP 401. YNAB rejected the PAT.</li>
 *   <li>{@link NotFoundError} — HTTP 404. Budget/account/category doesn't exist (or was deleted).</li>
 *   <li>{@link RateLimitError} — HTTP 429 after retries exhausted.</li>
 *   <li>{@link UpstreamError} — HTTP 403 (subscription lapsed) or 5xx (YNAB server fault).</li>
 * </ul>
 */
public class YnabError extends RuntimeException {
    public YnabError(String message) {
        super(message);
    }

    public YnabError(String message, Throwable cause) {
        super(message, cause);
    }

    public static class InvalidTokenError extends YnabError {
        public InvalidTokenError(String message) {
            super(message);
        }
    }

    public static class NotFoundError extends YnabError {
        public NotFoundError(String message) {
            super(message);
        }
    }

    public static class RateLimitError extends YnabError {
        public RateLimitError(String message) {
            super(message);
        }
    }

    public static class UpstreamError extends YnabError {
        public UpstreamError(String message) {
            super(message);
        }

        public UpstreamError(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
