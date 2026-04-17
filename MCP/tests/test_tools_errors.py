from formatting import BadInputError
from ynab_client import InvalidTokenError, NotFoundError, RateLimitError, UpstreamError
from tools._errors import error_from, bad_input


def test_invalid_token():
    """InvalidTokenError maps to the `InvalidToken` error type so the MCP client can distinguish auth failures from other errors."""
    assert error_from(InvalidTokenError("bad token")) == {
        "error": {"type": "InvalidToken", "message": "bad token"}
    }


def test_not_found():
    """NotFoundError maps to the `NotFound` error type, letting callers distinguish a missing resource from a server fault."""
    assert error_from(NotFoundError("no such budget")) == {
        "error": {"type": "NotFound", "message": "no such budget"}
    }


def test_rate_limit():
    """RateLimitError maps to the `RateLimit` error type so the LLM knows to suggest the user wait before retrying."""
    assert error_from(RateLimitError("rate limited")) == {
        "error": {"type": "RateLimit", "message": "rate limited"}
    }


def test_upstream():
    """UpstreamError (e.g. 500 or subscription lapsed) maps to the `UpstreamError` type, indicating the problem is on the YNAB side."""
    assert error_from(UpstreamError("500 upstream")) == {
        "error": {"type": "UpstreamError", "message": "500 upstream"}
    }


def test_bad_input_from_exception():
    """BadInputError (e.g. malformed date) maps to the `BadInput` type so callers know the problem is with the request, not the server."""
    assert error_from(BadInputError("bad date")) == {
        "error": {"type": "BadInput", "message": "bad date"}
    }


def test_bad_input_helper_with_candidates():
    """bad_input() builds a structured error that includes the offending field name and a list of valid candidates, giving the LLM enough context to self-correct."""
    result = bad_input("ambiguous account", field="account", candidates=["Checking", "Checking Savings"])
    assert result == {
        "error": {
            "type": "BadInput",
            "message": "ambiguous account",
            "field": "account",
            "candidates": ["Checking", "Checking Savings"],
        }
    }
