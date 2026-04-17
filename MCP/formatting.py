"""USD-hardcoded formatter + date/month parsers.

All currency formatting in the server passes through format_currency.
Date/month parsers validate inputs at the tool boundary and return the
exact string form YNAB's API expects.
"""

from __future__ import annotations

import re
from datetime import date


def format_currency(milliunits: int | None) -> str:
	"""Format YNAB milliunits as a USD display string.

	Examples:
	    12500   -> "$12.50"
	    -4200   -> "-$4.20"
	    1234560 -> "$1,234.56"
	    None    -> "$0.00"
	"""
	if milliunits is None:
		return "$0.00"
	amount = milliunits / 1000.0
	if amount < 0:
		return f"-${abs(amount):,.2f}"
	return f"${amount:,.2f}"


class BadInputError(ValueError):
	"""Raised when a tool argument fails client-side validation.

	Caught at the tool boundary and translated into a BadInput error dict."""


_DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def parse_date(value: str | None) -> str:
	"""Validate an ISO date string (YYYY-MM-DD) and return it unchanged.

	Raises BadInputError for any invalid input (wrong format, invalid
	calendar date, None, empty string)."""
	if not value or not _DATE_RE.match(value):
		raise BadInputError(f"Date must be YYYY-MM-DD, got: {value!r}")
	try:
		date.fromisoformat(value)
	except ValueError as exc:
		raise BadInputError(f"Invalid calendar date: {value!r} ({exc})") from exc
	return value


_YYYY_MM_RE = re.compile(r"^\d{4}-\d{2}$")
_YYYY_MM_01_RE = re.compile(r"^\d{4}-\d{2}-01$")


def parse_month(value: str | None) -> str:
	"""Normalize a YNAB month specifier to the API's expected form.

	Accepts:
	    "current"      -> "current"
	    "YYYY-MM"      -> "YYYY-MM-01"
	    "YYYY-MM-01"   -> "YYYY-MM-01"

	Raises BadInputError on any other input, including dates whose day != 01."""
	if value == "current":
		return "current"
	if value and _YYYY_MM_01_RE.match(value):
		parse_date(value)  # validates the calendar date
		return value
	if value and _YYYY_MM_RE.match(value):
		normalized = f"{value}-01"
		parse_date(normalized)
		return normalized
	raise BadInputError(
		f"Month must be 'current', YYYY-MM, or YYYY-MM-01 (day must be 01); got: {value!r}"
	)
