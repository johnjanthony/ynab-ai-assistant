from unittest.mock import MagicMock

import pytest
import requests

from ynab_client import (
    YNABClient,
    InvalidTokenError,
    NotFoundError,
    UpstreamError,
    RateLimitError,
)


def _fake_response(status_code: int, json_body: dict | None = None, headers: dict | None = None):
    resp = MagicMock(spec=requests.Response)
    resp.status_code = status_code
    resp.json.return_value = json_body or {}
    resp.headers = headers or {}
    return resp


def test_client_sets_authorization_header(monkeypatch):
    """The client attaches a Bearer token Authorization header at construction time and uses the canonical YNAB v1 base URL for every request."""
    captured = {}

    def fake_get(url, params=None, timeout=None):
        captured["url"] = url
        captured["params"] = params
        return _fake_response(200, {"data": {"budgets": []}})

    client = YNABClient(token="test-pat", timeout=30.0)
    monkeypatch.setattr(client._session, "get", fake_get)
    # Also capture the session header that was set at construction time
    assert client._session.headers["Authorization"] == "Bearer test-pat"
    client.get_budgets()
    assert captured["url"] == "https://api.ynab.com/v1/budgets"


def test_401_translates_to_invalid_token(monkeypatch):
    """A 401 response from the YNAB API is surfaced as InvalidTokenError containing the API's error detail, so callers get an actionable message rather than a raw HTTP error."""
    client = YNABClient(token="bad-pat", timeout=30.0)
    monkeypatch.setattr(
        client._session,
        "get",
        lambda *a, **kw: _fake_response(401, {"error": {"id": "401", "name": "unauthorized", "detail": "bad token"}}),
    )
    with pytest.raises(InvalidTokenError) as exc:
        client.get_budgets()
    assert "bad token" in str(exc.value)


def test_404_translates_to_not_found(monkeypatch):
    """A 404 from the API is converted to NotFoundError so tools can distinguish "resource missing" from auth and server errors."""
    client = YNABClient(token="t", timeout=30.0)
    monkeypatch.setattr(
        client._session,
        "get",
        lambda *a, **kw: _fake_response(404, {"error": {"id": "404.2", "name": "resource_not_found", "detail": "no such budget"}}),
    )
    with pytest.raises(NotFoundError):
        client.get_budget("missing-uuid")


def test_429_translates_to_rate_limit(monkeypatch):
    """After exhausting retries on 429 responses the client raises RateLimitError, signalling the caller to back off rather than silently dropping data."""
    client = YNABClient(token="t", timeout=30.0, retries=1)
    monkeypatch.setattr(
        client._session,
        "get",
        lambda *a, **kw: _fake_response(429, {"error": {"name": "too_many_requests"}}),
    )
    with pytest.raises(RateLimitError):
        client.get_budgets()


def test_500_translates_to_upstream(monkeypatch):
    """Persistent 5xx responses (after retries) are wrapped in UpstreamError so callers know the fault lies with the YNAB server, not local logic."""
    client = YNABClient(token="t", timeout=30.0, retries=1)
    monkeypatch.setattr(
        client._session,
        "get",
        lambda *a, **kw: _fake_response(500, {"error": {"name": "internal_server_error"}}),
    )
    with pytest.raises(UpstreamError):
        client.get_budgets()


def test_403_translates_to_upstream(monkeypatch):
    """A 403 (e.g. subscription lapsed) is surfaced as UpstreamError — it is not an auth token problem but an account-level restriction."""
    client = YNABClient(token="t", timeout=30.0)
    monkeypatch.setattr(
        client._session,
        "get",
        lambda *a, **kw: _fake_response(403, {"error": {"id": "403.1", "name": "subscription_lapsed", "detail": "subscription inactive"}}),
    )
    with pytest.raises(UpstreamError):
        client.get_budgets()


def test_get_budgets_returns_data_list(monkeypatch):
    """get_budgets() unwraps the YNAB envelope and returns the inner budgets list directly, so callers never deal with the `{"data": {...}}` wrapper."""
    client = YNABClient(token="t", timeout=30.0)
    monkeypatch.setattr(
        client._session,
        "get",
        lambda *a, **kw: _fake_response(200, {"data": {"budgets": [{"id": "b1", "name": "My Budget"}]}}),
    )
    budgets = client.get_budgets()
    assert budgets == [{"id": "b1", "name": "My Budget"}]


import time
from datetime import date


def _canned_accounts(sk: int = 1):
    return {"data": {"accounts": [{"id": "a1", "name": "Checking"}], "server_knowledge": sk}}


def test_get_accounts_caches_within_ttl(monkeypatch):
    """A second get_accounts call within the TTL window is served from the in-memory cache without hitting the network again."""
    call_count = {"n": 0}

    def fake_get(*a, **kw):
        call_count["n"] += 1
        return _fake_response(200, _canned_accounts())

    client = YNABClient(token="t", timeout=30.0, cache_ttl=300)
    monkeypatch.setattr(client._session, "get", fake_get)

    client.get_accounts("b1")
    client.get_accounts("b1")
    assert call_count["n"] == 1  # second call served from cache


def test_get_accounts_refetches_after_ttl(monkeypatch):
    """After the cache TTL expires, the next request goes to the network again — stale data is not served past the TTL window."""
    call_count = {"n": 0}

    def fake_get(*a, **kw):
        call_count["n"] += 1
        return _fake_response(200, _canned_accounts())

    now_fake = [1000.0]
    monkeypatch.setattr("ynab_client.time.monotonic", lambda: now_fake[0])

    client = YNABClient(token="t", timeout=30.0, cache_ttl=300)
    monkeypatch.setattr(client._session, "get", fake_get)

    client.get_accounts("b1")
    now_fake[0] += 301  # past TTL
    client.get_accounts("b1")
    assert call_count["n"] == 2


def test_transactions_cache_keyed_by_since_date(monkeypatch):
    """Transaction cache entries are keyed by (budget_id, since_date) so queries for different date ranges are cached independently."""
    call_urls = []

    def fake_get(url, params=None, timeout=None):
        call_urls.append((url, params))
        return _fake_response(200, {"data": {"transactions": []}})

    client = YNABClient(token="t", timeout=30.0, cache_ttl=300)
    monkeypatch.setattr(client._session, "get", fake_get)

    client.get_transactions_since("b1", "2026-01-01")
    client.get_transactions_since("b1", "2026-01-01")  # cache hit
    client.get_transactions_since("b1", "2025-01-01")  # different key -> new fetch
    assert len(call_urls) == 2


def test_transactions_superset_reuse(monkeypatch):
    """When a cached wide-window result already covers a narrower date range, the client filters and returns from cache rather than making a second HTTP call."""
    call_urls = []

    def fake_get(url, params=None, timeout=None):
        call_urls.append((url, params))
        return _fake_response(200, {"data": {"transactions": [
            {"id": "t1", "date": "2024-06-01", "amount": -1000, "deleted": False},
            {"id": "t2", "date": "2026-02-01", "amount": -2000, "deleted": False},
        ]}})

    client = YNABClient(token="t", timeout=30.0, cache_ttl=300)
    monkeypatch.setattr(client._session, "get", fake_get)

    client.get_transactions_since("b1", "2024-01-01")  # wide fetch
    narrow = client.get_transactions_since("b1", "2026-01-01")  # served from cached superset, filtered
    assert len(call_urls) == 1
    assert [t["id"] for t in narrow] == ["t2"]


def test_refresh_budget_cache_clears_entries(monkeypatch):
    """clear_budget_cache() removes all cached data for a budget so the next request fetches fresh data — essential after a budget mutation."""
    call_count = {"n": 0}

    def fake_get(*a, **kw):
        call_count["n"] += 1
        return _fake_response(200, _canned_accounts())

    client = YNABClient(token="t", timeout=30.0, cache_ttl=300)
    monkeypatch.setattr(client._session, "get", fake_get)

    client.get_accounts("b1")
    cleared = client.clear_budget_cache("b1")
    client.get_accounts("b1")
    assert call_count["n"] == 2
    assert "accounts" in cleared


def test_notfound_invalidates_cache(monkeypatch):
    """A 404 response automatically invalidates the cache for that budget, preventing stale cached data from masking the deletion."""
    responses = iter([
        _fake_response(200, _canned_accounts()),
        _fake_response(404, {"error": {"name": "not_found", "detail": "gone"}}),
    ])

    def fake_get(*a, **kw):
        return next(responses)

    client = YNABClient(token="t", timeout=30.0, cache_ttl=300)
    monkeypatch.setattr(client._session, "get", fake_get)

    client.get_accounts("b1")
    # Force a non-cached call path: simulate the next call being a different endpoint on same budget
    with pytest.raises(NotFoundError):
        client.get_budget("b1")
    # Cache for "b1" accounts should be cleared after 404
    assert ("accounts", "b1") not in client._cache


def test_superset_reuse_inherits_wider_timestamp(monkeypatch):
    """Derived filtered entries must inherit the source's fetched_at, so
    TTL semantics still bound effective age at one TTL window, not two."""
    call_count = {"n": 0}

    def fake_get(*a, **kw):
        call_count["n"] += 1
        return _fake_response(200, {"data": {"transactions": [
            {"id": "t-old", "date": "2024-06-01", "amount": -1000, "deleted": False},
            {"id": "t-new", "date": "2026-02-01", "amount": -2000, "deleted": False},
        ]}})

    now_fake = [1000.0]
    monkeypatch.setattr("ynab_client.time.monotonic", lambda: now_fake[0])

    client = YNABClient(token="t", timeout=30.0, cache_ttl=300)
    monkeypatch.setattr(client._session, "get", fake_get)

    # T=1000: wide fetch
    client.get_transactions_since("b1", "2024-01-01")
    assert call_count["n"] == 1

    # T=1290: narrow query served by superset reuse (filtered result cached
    # with INHERITED timestamp of 1000, not fresh 1290).
    now_fake[0] = 1290.0
    client.get_transactions_since("b1", "2026-01-01")
    assert call_count["n"] == 1  # still no new HTTP call

    # T=1310: wide entry is now 310s old (>= TTL=300), so also expired.
    # Narrow entry inherited fetched_at=1000 so it's also 310s old.
    # A query for either should force a refetch.
    now_fake[0] = 1310.0
    client.get_transactions_since("b1", "2026-01-01")
    assert call_count["n"] == 2  # refetched because inherited timestamp expired


def test_retries_on_429_then_succeeds(monkeypatch):
    """The client retries on 429 up to the configured limit and returns the successful response when the server stops rate-limiting."""
    responses = iter([
        _fake_response(429),
        _fake_response(429),
        _fake_response(200, {"data": {"budgets": [{"id": "b1"}]}}),
    ])
    sleeps = []

    monkeypatch.setattr("ynab_client.time.sleep", lambda s: sleeps.append(s))

    client = YNABClient(token="t", timeout=30.0, retries=3)
    monkeypatch.setattr(client._session, "get", lambda *a, **kw: next(responses))

    result = client.get_budgets()
    assert result == [{"id": "b1"}]
    assert len(sleeps) == 2  # slept between the 3 attempts


def test_retries_respects_retry_after_header(monkeypatch):
    """When the server provides a Retry-After header, the client sleeps for exactly that many seconds rather than using its own backoff schedule."""
    responses = iter([
        _fake_response(503, headers={"Retry-After": "7"}),
        _fake_response(200, {"data": {"budgets": []}}),
    ])
    sleeps = []
    monkeypatch.setattr("ynab_client.time.sleep", lambda s: sleeps.append(s))

    client = YNABClient(token="t", timeout=30.0, retries=3)
    monkeypatch.setattr(client._session, "get", lambda *a, **kw: next(responses))

    client.get_budgets()
    assert sleeps == [7.0]


def test_no_retry_on_404(monkeypatch):
    """404 (resource not found) is not retried — it is a deterministic client error, not a transient server fault."""
    call_count = {"n": 0}

    def fake_get(*a, **kw):
        call_count["n"] += 1
        return _fake_response(404, {"error": {"name": "not_found"}})

    client = YNABClient(token="t", timeout=30.0, retries=3)
    monkeypatch.setattr(client._session, "get", fake_get)

    with pytest.raises(NotFoundError):
        client.get_budgets()
    assert call_count["n"] == 1


def test_retries_exhausted_raises_rate_limit(monkeypatch):
    """When every retry attempt returns 429, the client raises RateLimitError after exactly `retries` attempts — it does not loop indefinitely."""
    call_count = {"n": 0}

    def fake_get(*a, **kw):
        call_count["n"] += 1
        return _fake_response(429)

    monkeypatch.setattr("ynab_client.time.sleep", lambda s: None)
    client = YNABClient(token="t", timeout=30.0, retries=3)
    monkeypatch.setattr(client._session, "get", fake_get)

    with pytest.raises(RateLimitError):
        client.get_budgets()
    assert call_count["n"] == 3
