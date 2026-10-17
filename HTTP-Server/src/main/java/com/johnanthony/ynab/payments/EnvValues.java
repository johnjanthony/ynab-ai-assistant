package com.johnanthony.ynab.payments;

import java.util.Optional;

/**
 * Checks settings that reach Spring through environment variables passed by the WinSW service XML.
 * WinSW expands {@code %VAR%} against the service account's environment, which holds Machine-scope
 * variables only, and leaves the literal {@code %VAR%} in place for a User-scope one instead of failing.
 */
final class EnvValues {

	private EnvValues() {}

	/** True when the value still holds a {@code %VAR%} placeholder. Same rule as {@code ExportTools}. */
	static boolean isUnexpandedPlaceholder(String value) {
		return value != null && value.matches(".*%[A-Za-z_][A-Za-z0-9_]*%.*");
	}

	/** Why {@code value} is unusable for {@code settingName}, or empty when it is usable. */
	static Optional<String> problem(String settingName, String value) {
		if (value == null || value.isBlank()) return Optional.of(settingName + " is not set");
		if (isUnexpandedPlaceholder(value)) {
			return Optional.of(settingName + " is the unexpanded placeholder " + value + ": set that variable at Machine scope so the Windows Service can see it");
		}
		return Optional.empty();
	}
}
