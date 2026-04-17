import pytest

from tools._resolve import resolve_account, resolve_category, ResolveResult


class FakeClient:
    def __init__(self, accounts=None, category_groups=None):
        self._accounts = accounts or []
        self._category_groups = category_groups or []
    def get_accounts(self, budget_id):
        return self._accounts
    def get_categories(self, budget_id):
        return self._category_groups


def test_resolve_account_uuid_passthrough():
    """A value that looks like a UUID is treated as an already-resolved account ID and returned without fuzzy matching."""
    client = FakeClient(accounts=[{"id": "abc-123", "name": "Checking", "closed": False, "deleted": False}])
    result = resolve_account("abc-123", "b1", client)
    assert result.id == "abc-123"
    assert result.error is None


def test_resolve_account_name_exact_match():
    """An exact (case-sensitive) account name match resolves to that account's ID without ambiguity."""
    client = FakeClient(accounts=[
        {"id": "a1", "name": "Checking", "closed": False, "deleted": False},
        {"id": "a2", "name": "Savings", "closed": False, "deleted": False},
    ])
    result = resolve_account("Checking", "b1", client)
    assert result.id == "a1"


def test_resolve_account_case_insensitive_substring():
    """Account lookup is case-insensitive and matches on substring, so natural-language input like "credit" finds "Credit Card"."""
    client = FakeClient(accounts=[
        {"id": "a1", "name": "Credit Card", "closed": False, "deleted": False},
        {"id": "a2", "name": "Mortgage", "closed": False, "deleted": False},
    ])
    result = resolve_account("credit", "b1", client)
    assert result.id == "a1"


def test_resolve_account_no_match_returns_error_with_candidates():
    """When no account name matches the query, an error is returned with all open accounts listed as candidates so the LLM can prompt the user to pick one."""
    client = FakeClient(accounts=[
        {"id": "a1", "name": "Checking", "closed": False, "deleted": False},
        {"id": "a2", "name": "Savings", "closed": False, "deleted": False},
    ])
    result = resolve_account("Brokerage", "b1", client)
    assert result.id is None
    assert result.error["error"]["type"] == "BadInput"
    assert "Checking" in result.error["error"]["candidates"]


def test_resolve_account_ambiguous_returns_error_with_candidates():
    """When the query matches more than one account name (e.g. "checking" hits both "Checking" and "Checking Savings"), an error with all matches is returned so the caller can ask for clarification."""
    client = FakeClient(accounts=[
        {"id": "a1", "name": "Checking", "closed": False, "deleted": False},
        {"id": "a2", "name": "Checking Savings", "closed": False, "deleted": False},
    ])
    result = resolve_account("checking", "b1", client)
    assert result.id is None
    assert result.error["error"]["candidates"] == ["Checking", "Checking Savings"]


def test_resolve_account_excludes_closed_and_deleted():
    """Closed and deleted accounts are excluded from name matching — only active open accounts are eligible for resolution."""
    client = FakeClient(accounts=[
        {"id": "a1", "name": "Checking", "closed": True, "deleted": False},
        {"id": "a2", "name": "Checking", "closed": False, "deleted": False},
    ])
    result = resolve_account("checking", "b1", client)
    assert result.id == "a2"


def test_resolve_category_flattens_groups():
    """resolve_category searches across all category groups, so the caller can provide just the category name without knowing which group it belongs to."""
    client = FakeClient(category_groups=[
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c1", "name": "Groceries", "deleted": False, "hidden": False},
            {"id": "c2", "name": "Restaurants", "deleted": False, "hidden": False},
        ]},
    ])
    result = resolve_category("Groceries", "b1", client)
    assert result.id == "c1"


def test_resolve_category_skips_hidden_and_system_groups():
    """System groups (e.g. "Credit Card Payments") and hidden groups are excluded from resolution, so a category name like "Visa" in a non-system group wins over the same name in a credit card payment group."""
    client = FakeClient(category_groups=[
        {"name": "Credit Card Payments", "deleted": False, "hidden": False, "categories": [
            {"id": "skip1", "name": "Visa", "deleted": False, "hidden": False},
        ]},
        {"name": "Hidden Group", "deleted": False, "hidden": True, "categories": [
            {"id": "skip2", "name": "Old", "deleted": False, "hidden": True},
        ]},
        {"name": "Everyday", "deleted": False, "hidden": False, "categories": [
            {"id": "c1", "name": "Visa", "deleted": False, "hidden": False},
        ]},
    ])
    result = resolve_category("Visa", "b1", client)
    assert result.id == "c1"  # only the non-system match
