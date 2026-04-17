"""Shared pytest fixtures."""

from __future__ import annotations

import pytest

from config import Config
from tools._context import ToolContext


class FakeClient:
	"""Drop-in stand-in for YNABClient. Tests set return values per method."""
	def __init__(self) -> None:
		self.budgets: list[dict] = []
		self.accounts: dict[str, list[dict]] = {}
		self.category_groups: dict[str, list[dict]] = {}
		self.transactions_by_since: dict[tuple[str, str], list[dict]] = {}
		self.account_transactions: dict[tuple[str, str, str], list[dict]] = {}
		self.category_transactions: dict[tuple[str, str, str], list[dict]] = {}
		self.scheduled: dict[str, list[dict]] = {}
		self.months: dict[tuple[str, str], dict] = {}
		self.cache_cleared: list[str] = []

	def get_budgets(self):
		return self.budgets

	def get_budget(self, budget_id):
		from ynab_client import NotFoundError
		for b in self.budgets:
			if b["id"] == budget_id:
				return b
		raise NotFoundError(f"budget {budget_id}")

	def get_accounts(self, budget_id):
		return self.accounts.get(budget_id, [])

	def get_categories(self, budget_id):
		return self.category_groups.get(budget_id, [])

	def get_transactions_since(self, budget_id, since_date):
		return self.transactions_by_since.get((budget_id, since_date), [])

	def get_account_transactions(self, budget_id, account_id, since_date):
		return self.account_transactions.get((budget_id, account_id, since_date), [])

	def get_category_transactions(self, budget_id, category_id, since_date):
		return self.category_transactions.get((budget_id, category_id, since_date), [])

	def get_scheduled_transactions(self, budget_id):
		return self.scheduled.get(budget_id, [])

	def get_month(self, budget_id, month):
		from ynab_client import NotFoundError
		m = self.months.get((budget_id, month))
		if m is None:
			raise NotFoundError(f"month {month} not found")
		return m

	def clear_budget_cache(self, budget_id):
		self.cache_cleared.append(budget_id)
		return ["accounts", "transactions"]


def _make_config(default_budget_id: str | None = "default-budget") -> Config:
	return Config(
		token="t",
		default_budget_id=default_budget_id,
		request_timeout=30.0,
		cache_ttl=300,
		export_dir="./exports",
		transport="stdio",
		http_host="127.0.0.1",
		http_port=8765,
		http_api_key=None,
	)


@pytest.fixture
def fake_client() -> FakeClient:
	return FakeClient()


@pytest.fixture
def ctx(fake_client) -> ToolContext:
	return ToolContext(client=fake_client, cfg=_make_config())


@pytest.fixture
def ctx_no_default(fake_client) -> ToolContext:
	return ToolContext(client=fake_client, cfg=_make_config(default_budget_id=None))
