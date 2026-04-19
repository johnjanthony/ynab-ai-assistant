package com.johnanthony.ynab.tools;

import java.util.List;

/**
 * Raised when a tool argument fails validation (malformed date, unknown
 * format, out-of-range limit, etc). Exists as a distinct type so
 * {@link ToolUtils#errorFrom(Exception)} can classify the failure as
 * {@code "BadInput"} in the tool response — telling the LLM "the user's
 * argument is wrong, retry with different input" rather than the wrong
 * {@code "UpstreamError"} that a plain {@code IllegalArgumentException}
 * would have produced.
 *
 * <p>{@link #field()} and {@link #candidates()} carry the same
 * structured context that {@link ToolUtils#badInput(String, String, List)}
 * embeds in synchronous error maps — so bubbling or catching-and-mapping
 * produce equivalent response shapes.
 *
 * <p>The companion pattern {@link ToolUtils#badInput(String, String, List)}
 * is still available for synchronous validation that wants to return a
 * map directly (no stack unwind); both paths converge on the same wire
 * shape.
 */
public final class BadInputException extends RuntimeException {

	private final String field;
	private final List<String> candidates;

	public BadInputException(String message) {
		this(message, null, null, null);
	}

	public BadInputException(String message, String field) {
		this(message, field, null, null);
	}

	public BadInputException(String message, String field, List<String> candidates) {
		this(message, field, candidates, null);
	}

	public BadInputException(String message, String field, List<String> candidates, Throwable cause) {
		super(message, cause);
		this.field = field;
		this.candidates = candidates;
	}

	public String field() {
		return field;
	}

	public List<String> candidates() {
		return candidates;
	}
}
