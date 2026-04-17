package com.johnanthony.ynab.client;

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
