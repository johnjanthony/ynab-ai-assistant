from datetime import date

import pytest

from frequency import expand_occurrences, UnknownFrequencyError


def test_never_returns_single_occurrence():
    """A "never" scheduled transaction fires exactly once (on its date_next) and never again, regardless of the through_date window."""
    result = expand_occurrences(
        frequency="never",
        date_next=date(2026, 4, 16),
        through_date=date(2026, 12, 31),
    )
    assert result == [date(2026, 4, 16)]


def test_daily_two_week_window():
    """Daily frequency produces one occurrence per calendar day with no gaps or duplicates across a multi-day window."""
    result = expand_occurrences(
        frequency="daily",
        date_next=date(2026, 4, 1),
        through_date=date(2026, 4, 14),
    )
    assert result == [date(2026, 4, d) for d in range(1, 15)]


def test_weekly():
    """Weekly frequency lands on the same day of the week each time, with exactly 7-day spacing between occurrences."""
    result = expand_occurrences(
        frequency="weekly",
        date_next=date(2026, 4, 1),
        through_date=date(2026, 4, 29),
    )
    assert result == [date(2026, 4, 1), date(2026, 4, 8), date(2026, 4, 15), date(2026, 4, 22), date(2026, 4, 29)]


def test_every_other_week():
    """Every-other-week frequency fires every 14 days and stops at (not beyond) the through_date."""
    result = expand_occurrences(
        frequency="everyOtherWeek",
        date_next=date(2026, 4, 1),
        through_date=date(2026, 5, 13),
    )
    assert result == [date(2026, 4, 1), date(2026, 4, 15), date(2026, 4, 29), date(2026, 5, 13)]


def test_every_4_weeks():
    """Every-4-weeks frequency fires every 28 days — distinct from monthly, which targets the same day-of-month."""
    result = expand_occurrences(
        frequency="every4Weeks",
        date_next=date(2026, 4, 1),
        through_date=date(2026, 6, 24),
    )
    assert result == [date(2026, 4, 1), date(2026, 4, 29), date(2026, 5, 27), date(2026, 6, 24)]


def test_through_date_excludes_future():
    """The through_date is an inclusive upper bound; an occurrence one day past it is omitted."""
    result = expand_occurrences(
        frequency="weekly",
        date_next=date(2026, 4, 1),
        through_date=date(2026, 4, 7),  # one day before the second occurrence
    )
    assert result == [date(2026, 4, 1)]


def test_unknown_frequency_raises():
    """An unrecognised frequency string raises UnknownFrequencyError rather than silently returning an empty list or guessing."""
    with pytest.raises(UnknownFrequencyError):
        expand_occurrences(
            frequency="weirdly",
            date_next=date(2026, 4, 1),
            through_date=date(2026, 5, 1),
        )


def test_monthly_preserves_day_of_month():
    """Monthly frequency anchors to the original day-of-month every month, so a 15th-of-month transaction always falls on the 15th."""
    result = expand_occurrences(
        frequency="monthly",
        date_next=date(2026, 1, 15),
        through_date=date(2026, 6, 15),
    )
    assert result == [date(y, m, 15) for (y, m) in [(2026, 1), (2026, 2), (2026, 3), (2026, 4), (2026, 5), (2026, 6)]]


def test_monthly_handles_jan31_to_feb():
    """Monthly-on-the-31st doesn't drift permanently after Feb clamps to 28: relativedelta re-anchors each month from the original start, so March returns to the 31st instead of staying at Feb 28."""
    # relativedelta rolls to last valid day; Feb of a non-leap year is 28
    result = expand_occurrences(
        frequency="monthly",
        date_next=date(2026, 1, 31),
        through_date=date(2026, 3, 31),
    )
    assert result == [date(2026, 1, 31), date(2026, 2, 28), date(2026, 3, 31)]


def test_every_other_month():
    """Every-other-month frequency skips the intervening months, landing on the same day-of-month two months apart."""
    result = expand_occurrences(
        frequency="everyOtherMonth",
        date_next=date(2026, 1, 10),
        through_date=date(2026, 7, 10),
    )
    assert result == [date(2026, 1, 10), date(2026, 3, 10), date(2026, 5, 10), date(2026, 7, 10)]


def test_yearly():
    """Yearly frequency produces one occurrence per calendar year on the same month and day."""
    result = expand_occurrences(
        frequency="yearly",
        date_next=date(2024, 4, 1),
        through_date=date(2027, 4, 1),
    )
    assert result == [date(2024, 4, 1), date(2025, 4, 1), date(2026, 4, 1), date(2027, 4, 1)]


def test_twice_a_month_two_month_window():
    """TwiceAMonth produces a pair of occurrences per month: the anchor day and anchor+15, both within each calendar month."""
    # Anchor = 5th, pair = 5th + 20th each month (5 + 15 = 20)
    result = expand_occurrences(
        frequency="twiceAMonth",
        date_next=date(2026, 4, 5),
        through_date=date(2026, 5, 31),
    )
    assert result == [
        date(2026, 4, 5), date(2026, 4, 20),
        date(2026, 5, 5), date(2026, 5, 20),
    ]


def test_twice_a_month_does_not_drift_across_31_day_month():
    """TwiceAMonth anchor resets each month to the original day-of-month. Naive `+15d` accumulation would give Jun 4 instead of Jun 5; correct behaviour recomputes anchor as `date_next + relativedelta(months=i)` so the pair stays anchored on the 5th and 20th regardless of month length."""
    # Naive "+15 days" would give: Apr 5, Apr 20, May 5, May 20, Jun 4, ...
    # Correct: Apr 5, Apr 20, May 5, May 20, Jun 5, Jun 20 (anchor reset each month)
    result = expand_occurrences(
        frequency="twiceAMonth",
        date_next=date(2026, 4, 5),
        through_date=date(2026, 6, 30),
    )
    assert result == [
        date(2026, 4, 5), date(2026, 4, 20),
        date(2026, 5, 5), date(2026, 5, 20),
        date(2026, 6, 5), date(2026, 6, 20),
    ]


def test_twice_a_month_second_occurrence_past_through_date_excluded():
    """When the second occurrence of a TwiceAMonth pair falls past the through_date, only the first occurrence is included — there is no partial-pair emission."""
    result = expand_occurrences(
        frequency="twiceAMonth",
        date_next=date(2026, 4, 5),
        through_date=date(2026, 4, 15),
    )
    assert result == [date(2026, 4, 5)]


def test_twice_a_month_anchor_on_31st_rolls_through_feb():
    """TwiceAMonth with a 31st anchor correctly clamps Feb to 28 but returns to 31 in March — the anchor re-derives from the original date_next each month so short-month clamping doesn't cause permanent drift."""
    # Anchor = Jan 31, computed as date_next + relativedelta(months=i) for i=0,1,2:
    #   i=0: Jan 31          pair: Feb 15 (Jan 31 + 15d)
    #   i=1: Feb 28 (clamped) pair: Mar 15 (Feb 28 + 15d)
    #   i=2: Mar 31          pair: Apr 15 (outside through_date Mar 31 -> skipped)
    # Anchor re-computes from the ORIGINAL date_next each month, so the on-the-31st
    # anchor returns in March after Feb's clamp — no drift.
    result = expand_occurrences(
        frequency="twiceAMonth",
        date_next=date(2026, 1, 31),
        through_date=date(2026, 3, 31),
    )
    assert result == [
        date(2026, 1, 31), date(2026, 2, 15),
        date(2026, 2, 28), date(2026, 3, 15),
        date(2026, 3, 31),
    ]
