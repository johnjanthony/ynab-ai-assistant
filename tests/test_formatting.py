import pytest

from formatting import format_currency


def test_format_currency_positive():
    """Positive milliunits render as `$X.XX` with no sign prefix."""
    assert format_currency(12500) == "$12.50"


def test_format_currency_negative():
    """Negative milliunits render with a leading `-` before the `$` symbol (e.g. `-$4.20`) so negative amounts read correctly at a glance."""
    assert format_currency(-4200) == "-$4.20"


def test_format_currency_zero():
    """Zero formats as `$0.00` rather than empty or `-$0.00`."""
    assert format_currency(0) == "$0.00"


def test_format_currency_none():
    """Missing/null milliunits (e.g. an account without a reconciled balance) safely format as `$0.00` rather than raising."""
    assert format_currency(None) == "$0.00"


def test_format_currency_thousands_separator():
    """Amounts over $1,000 include a comma thousands separator for readability."""
    assert format_currency(1_234_560) == "$1,234.56"


def test_format_currency_large_negative():
    """Large negative amounts use both thousands separators and the `-$` prefix, with standard 2-decimal rounding."""
    assert format_currency(-12_345_678) == "-$12,345.68"


from formatting import parse_date, BadInputError


def test_parse_date_valid():
    """A well-formed YYYY-MM-DD string passes through unchanged — the canonical API date format is accepted as-is."""
    assert parse_date("2026-04-16") == "2026-04-16"


def test_parse_date_invalid_format():
    """Dates in non-ISO formats (e.g. MM/DD/YYYY) are rejected with a BadInputError that hints at the expected YYYY-MM-DD shape."""
    with pytest.raises(BadInputError) as exc:
        parse_date("04/16/2026")
    assert "YYYY-MM-DD" in str(exc.value)


def test_parse_date_invalid_month():
    """Calendar-impossible dates (month 13, day 32, etc.) are rejected — the parser validates real calendar dates, not just format."""
    with pytest.raises(BadInputError):
        parse_date("2026-13-01")


def test_parse_date_empty():
    """An empty string is rejected outright rather than silently producing a default or None."""
    with pytest.raises(BadInputError):
        parse_date("")


from formatting import parse_month


def test_parse_month_full_iso():
    """A full ISO date string with day=01 is accepted as a valid month identifier and returned unchanged."""
    assert parse_month("2026-03-01") == "2026-03-01"


def test_parse_month_yyyy_mm():
    """The short YYYY-MM form is normalised to the first of the month (YYYY-MM-01) so callers don't have to supply the day."""
    assert parse_month("2026-03") == "2026-03-01"


def test_parse_month_current():
    """The literal string `"current"` is passed through unchanged — it is a sentinel the YNAB API understands as the current month."""
    assert parse_month("current") == "current"


def test_parse_month_invalid_day():
    """YNAB month endpoints require day=01; passing any other day (e.g. the 15th) is rejected to prevent silent off-by-one errors."""
    # YNAB month endpoints require day=01
    with pytest.raises(BadInputError):
        parse_month("2026-03-15")


def test_parse_month_invalid_format():
    """Free-text month names (e.g. "March 2026") are rejected — only ISO-based formats and "current" are supported."""
    with pytest.raises(BadInputError):
        parse_month("March 2026")


def test_parse_month_empty():
    """An empty string is rejected rather than silently defaulting to some month."""
    with pytest.raises(BadInputError):
        parse_month("")
