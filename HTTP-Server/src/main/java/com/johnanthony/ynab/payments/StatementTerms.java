package com.johnanthony.ynab.payments;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A credit card's statement closing day and payment due day, read from a line in its YNAB account
 * note such as {@code statement: closes 22, due 16}. John edits the note in the YNAB app; the API can
 * read account notes but not write them. A day past the end of a month means that month's last day.
 */
public record StatementTerms(int closeDay, int dueDay) {

	private static final Pattern MARKER = Pattern.compile("statement:", Pattern.CASE_INSENSITIVE);
	private static final Pattern LINE = Pattern.compile("statement:\\s*closes\\s+(\\d{1,2})\\s*,\\s*due\\s+(\\d{1,2})", Pattern.CASE_INSENSITIVE);

	/**
	 * Empty when the note has no {@code statement:} text, which is how a card opts out. Throws when the
	 * text is there but malformed, so a typo surfaces as a problem instead of silently opting the card out.
	 */
	public static Optional<StatementTerms> parse(String note) {
		if (note == null) return Optional.empty();
		Matcher marker = MARKER.matcher(note);
		if (!marker.find()) return Optional.empty();

		Matcher line = LINE.matcher(note);
		if (!line.find()) throw new IllegalArgumentException("found '" + restOfLine(note, marker.start()) + "'");

		int closeDay = Integer.parseInt(line.group(1));
		int dueDay = Integer.parseInt(line.group(2));
		if (closeDay < 1 || closeDay > 31 || dueDay < 1 || dueDay > 31) {
			throw new IllegalArgumentException("'" + line.group() + "' has a day outside 1-31");
		}
		return Optional.of(new StatementTerms(closeDay, dueDay));
	}

	private static String restOfLine(String text, int start) {
		int end = text.indexOf('\n', start);
		return (end < 0 ? text.substring(start) : text.substring(start, end)).trim();
	}
}
