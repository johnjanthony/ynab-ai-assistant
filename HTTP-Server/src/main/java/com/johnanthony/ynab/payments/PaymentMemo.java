package com.johnanthony.ynab.payments;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The memo on a scheduled payment the scheduler created, for example
 * {@code auto: statement closed 2026-10-22 ($512.34)}. The close date ties the entry to its cycle, and
 * the amount records what the scheduler wrote: an entry whose amount no longer matches its memo was
 * edited by John and is never touched again.
 */
public record PaymentMemo(LocalDate close, long amountMilliunits) {

	private static final String PREFIX = "auto: statement closed ";
	private static final Pattern FORM = Pattern.compile(Pattern.quote(PREFIX) + "(\\d{4}-\\d{2}-\\d{2}) \\(\\$(\\d{1,3}(?:,\\d{3})*\\.\\d{2})\\)");

	public static String format(LocalDate close, long amountMilliunits) {
		return PREFIX + close + " (" + dollars(amountMilliunits) + ")";
	}

	/** Milliunits as dollars with thousands separators, for example {@code $1,234.56}. */
	static String dollars(long amountMilliunits) {
		BigDecimal dollars = BigDecimal.valueOf(amountMilliunits, 3).setScale(2, RoundingMode.HALF_UP);
		return "$" + String.format(Locale.US, "%,.2f", dollars);
	}

	/** Empty for null or any memo not in exactly the {@link #format} form. */
	public static Optional<PaymentMemo> parse(String memo) {
		if (memo == null) return Optional.empty();
		Matcher m = FORM.matcher(memo);
		if (!m.matches()) return Optional.empty();
		try {
			LocalDate close = LocalDate.parse(m.group(1));
			long amount = new BigDecimal(m.group(2).replace(",", "")).movePointRight(3).longValueExact();
			return Optional.of(new PaymentMemo(close, amount));
		} catch (DateTimeParseException e) {
			return Optional.empty();
		}
	}
}
