"""Scheduled-transaction occurrence expansion.

YNAB returns only the next occurrence date (`date_next`); the server projects
forward using the frequency enum. See spec §6.3 for the full table, including
the `twiceAMonth` algorithm which anchors on day-of-month (not rolling +15d)
to avoid drift on 31-day months.
"""

from __future__ import annotations

from datetime import date, timedelta

from dateutil.relativedelta import relativedelta


class UnknownFrequencyError(ValueError):
	"""Raised when an unrecognized frequency string is passed."""


_FIXED_DAY_STEPS: dict[str, int] = {
	"daily": 1,
	"weekly": 7,
	"everyOtherWeek": 14,
	"every4Weeks": 28,
}


_FIXED_MONTH_STEPS: dict[str, int] = {
	"monthly": 1,
	"everyOtherMonth": 2,
	"every3Months": 3,
	"every4Months": 4,
	"twiceAYear": 6,
	"yearly": 12,
	"everyOtherYear": 24,
}


def expand_occurrences(
	frequency: str,
	date_next: date,
	through_date: date,
) -> list[date]:
	"""Expand a scheduled transaction's occurrences from `date_next` through
	`through_date` (inclusive), using the given frequency enum value.

	Returns an empty list if `date_next > through_date`.
	Raises UnknownFrequencyError for unrecognized frequency strings."""
	if date_next > through_date:
		return []
	if frequency == "never":
		return [date_next]
	if frequency in _FIXED_DAY_STEPS:
		return _expand_fixed_days(date_next, through_date, _FIXED_DAY_STEPS[frequency])
	if frequency in _FIXED_MONTH_STEPS:
		return _expand_fixed_months(date_next, through_date, _FIXED_MONTH_STEPS[frequency])
	if frequency == "twiceAMonth":
		return _expand_twice_a_month(date_next, through_date)
	raise UnknownFrequencyError(f"Unknown frequency: {frequency!r}")


def _expand_fixed_days(start: date, end: date, step_days: int) -> list[date]:
	occurrences: list[date] = []
	current = start
	while current <= end:
		occurrences.append(current)
		current = current + timedelta(days=step_days)
	return occurrences


def _expand_fixed_months(start: date, end: date, step_months: int) -> list[date]:
	"""Expand `i*step_months` offsets from `start` until we exceed `end`.
	Computing each offset from `start` (not chaining from the previous
	result) anchors to the original day-of-month — so monthly-on-the-31st
	produces Jan 31, Feb 28, Mar 31, Apr 30, May 31, ... instead of
	drifting earlier after each Feb clamp."""
	occurrences: list[date] = []
	i = 0
	while True:
		target = start + relativedelta(months=step_months * i)  # anchor to start, not chained, to avoid day-of-month drift after Feb clamp
		if target > end:
			break
		occurrences.append(target)
		i += 1
	return occurrences


def _expand_twice_a_month(date_next: date, through_date: date) -> list[date]:
	"""Two occurrences per month, 15 days apart, anchored on `date_next`'s
	day-of-month. Each month's anchor is computed as date_next + (i months),
	so an on-the-31st transaction stays on the 31st (clamped to last valid
	day in shorter months like February) rather than drifting earlier each
	time a clamp occurs. See spec §6.3 note.

	The 15-day gap between the pair still chains from the current anchor
	— that's intra-month behavior, not cross-month drift."""
	occurrences: list[date] = []
	i = 0
	while True:
		anchor = date_next + relativedelta(months=i)
		if anchor > through_date:
			break
		occurrences.append(anchor)
		pair_second = anchor + timedelta(days=15)
		if pair_second <= through_date:
			occurrences.append(pair_second)
		i += 1
	return occurrences
