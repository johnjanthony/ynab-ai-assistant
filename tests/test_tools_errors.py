from formatting import BadInputError
from ynab_client import InvalidTokenError, NotFoundError, RateLimitError, UpstreamError
from tools._errors import error_from, bad_input


def test_invalid_token():
    assert error_from(InvalidTokenError("bad token")) == {
        "error": {"type": "InvalidToken", "message": "bad token"}
    }


def test_not_found():
    assert error_from(NotFoundError("no such budget")) == {
        "error": {"type": "NotFound", "message": "no such budget"}
    }


def test_rate_limit():
    assert error_from(RateLimitError("rate limited")) == {
        "error": {"type": "RateLimit", "message": "rate limited"}
    }


def test_upstream():
    assert error_from(UpstreamError("500 upstream")) == {
        "error": {"type": "UpstreamError", "message": "500 upstream"}
    }


def test_bad_input_from_exception():
    assert error_from(BadInputError("bad date")) == {
        "error": {"type": "BadInput", "message": "bad date"}
    }


def test_bad_input_helper_with_candidates():
    result = bad_input("ambiguous account", field="account", candidates=["Checking", "Checking Savings"])
    assert result == {
        "error": {
            "type": "BadInput",
            "message": "ambiguous account",
            "field": "account",
            "candidates": ["Checking", "Checking Savings"],
        }
    }
