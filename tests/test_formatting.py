import pytest

from formatting import format_currency


def test_format_currency_positive():
    assert format_currency(12500) == "$12.50"


def test_format_currency_negative():
    assert format_currency(-4200) == "-$4.20"


def test_format_currency_zero():
    assert format_currency(0) == "$0.00"


def test_format_currency_none():
    assert format_currency(None) == "$0.00"


def test_format_currency_thousands_separator():
    assert format_currency(1_234_560) == "$1,234.56"


def test_format_currency_large_negative():
    assert format_currency(-12_345_678) == "-$12,345.68"


from formatting import parse_date, BadInputError


def test_parse_date_valid():
    assert parse_date("2026-04-16") == "2026-04-16"


def test_parse_date_invalid_format():
    with pytest.raises(BadInputError) as exc:
        parse_date("04/16/2026")
    assert "YYYY-MM-DD" in str(exc.value)


def test_parse_date_invalid_month():
    with pytest.raises(BadInputError):
        parse_date("2026-13-01")


def test_parse_date_empty():
    with pytest.raises(BadInputError):
        parse_date("")


from formatting import parse_month


def test_parse_month_full_iso():
    assert parse_month("2026-03-01") == "2026-03-01"


def test_parse_month_yyyy_mm():
    assert parse_month("2026-03") == "2026-03-01"


def test_parse_month_current():
    assert parse_month("current") == "current"


def test_parse_month_invalid_day():
    # YNAB month endpoints require day=01
    with pytest.raises(BadInputError):
        parse_month("2026-03-15")


def test_parse_month_invalid_format():
    with pytest.raises(BadInputError):
        parse_month("March 2026")


def test_parse_month_empty():
    with pytest.raises(BadInputError):
        parse_month("")
