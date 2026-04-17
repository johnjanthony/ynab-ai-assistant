"""YNAB MCP server entry point.

Reads configuration from environment, instantiates the YNABClient and
the tool context, registers all 11 tools, and dispatches to stdio or
HTTP transport per YNAB_MCP_TRANSPORT.

Run locally (stdio):
    python server.py

Run as HTTP server:
    YNAB_MCP_TRANSPORT=http YNAB_MCP_API_KEY=... python server.py
"""

from __future__ import annotations

import sys
from typing import Any

from fastmcp import FastMCP

from config import Config, MissingTokenError
from tools import (
	export_transactions,
	find_last_transactions,
	get_month_budget,
	list_accounts,
	list_budgets,
	list_categories,
	list_scheduled_transactions,
	project_account_balance,
	refresh_budget_cache,
	search_transactions,
	spending_summary,
)
from tools._context import ToolContext
from ynab_client import YNABClient


mcp = FastMCP("ynab-financial-assistant")


def _make_context() -> ToolContext:
	try:
		cfg = Config.from_env()
	except MissingTokenError as exc:
		print(f"ERROR: {exc}", file=sys.stderr)
		sys.exit(1)
	client = YNABClient(
		token=cfg.token,
		timeout=cfg.request_timeout,
		cache_ttl=cfg.cache_ttl,
	)
	return ToolContext(client=client, cfg=cfg)


_ctx = _make_context()


# Tool wrappers are underscore-prefixed to avoid shadowing the imported business-logic functions
# that share the same bare name (e.g., list_budgets from tools/).
@mcp.tool(name="list_budgets")
def _list_budgets() -> Any:
	"""Return all budgets the server can see. Call once per session when you don't know the budget_id."""
	return list_budgets(_ctx)


@mcp.tool(name="list_accounts")
def _list_accounts(budget_id: str | None = None, include_closed: bool = False) -> Any:
	"""List accounts in a budget. Pass budget_id to target a specific budget; omit to use the default. Set include_closed=true to include closed accounts. Returns id, name, type, on_budget, closed, and formatted balances."""
	return list_accounts(_ctx, budget_id=budget_id, include_closed=include_closed)


@mcp.tool(name="list_categories")
def _list_categories(budget_id: str | None = None) -> Any:
	"""List category groups and categories for the current month. Pass budget_id to target a specific budget; omit to use the default. Each category has an overdrawn bool flag."""
	return list_categories(_ctx, budget_id=budget_id)


@mcp.tool(name="find_last_transactions")
def _find_last_transactions(query: str, budget_id: str | None = None, limit: int = 5) -> Any:
	"""Find the most recent transactions whose payee_name, memo, or category_name contains query (case-insensitive). Searches the last 365 days, widens to 3 years if zero hits. limit controls max results returned (default 5). Pass budget_id to target a specific budget."""
	return find_last_transactions(_ctx, query=query, budget_id=budget_id, limit=limit)


@mcp.tool(name="search_transactions")
def _search_transactions(
	budget_id: str | None = None,
	query: str | None = None,
	start_date: str | None = None,
	end_date: str | None = None,
	account: str | None = None,
	category: str | None = None,
	min_amount: float | None = None,
	max_amount: float | None = None,
	limit: int = 50,
) -> Any:
	"""Structured transaction search. Pass budget_id to target a specific budget. Filter by query (substring across payee/memo/category), start_date, end_date, account (UUID or name), category (UUID or name), min_amount, max_amount (magnitude-based, whole currency units), and limit (1-200)."""
	return search_transactions(
		_ctx,
		budget_id=budget_id,
		query=query,
		start_date=start_date,
		end_date=end_date,
		account=account,
		category=category,
		min_amount=min_amount,
		max_amount=max_amount,
		limit=limit,
	)


@mcp.tool(name="spending_summary")
def _spending_summary(
	start_date: str | None = None,
	end_date: str | None = None,
	group_by: str = "category",
	budget_id: str | None = None,
	filter_category: str | None = None,
	filter_payee: str | None = None,
	filter_month: str | None = None,
) -> Any:
	"""Aggregate spending over a date range. Pass budget_id to target a specific budget. group_by = 'category' | 'payee' | 'month'. filter_category and filter_payee narrow results by category or payee name. filter_month (YYYY-MM) is a shortcut that overrides start_date / end_date. Net-by-category semantics: refunds reduce category totals; income goes to inflow_total; transfers excluded."""
	return spending_summary(
		_ctx,
		start_date=start_date,
		end_date=end_date,
		group_by=group_by,
		budget_id=budget_id,
		filter_category=filter_category,
		filter_payee=filter_payee,
		filter_month=filter_month,
	)


@mcp.tool(name="get_month_budget")
def _get_month_budget(month: str, budget_id: str | None = None) -> Any:
	"""Retrospective budget-vs-actual for a month. month accepts YYYY-MM, YYYY-MM-01, or 'current'. Pass budget_id to target a specific budget."""
	return get_month_budget(_ctx, month=month, budget_id=budget_id)


@mcp.tool(name="list_scheduled_transactions")
def _list_scheduled_transactions(budget_id: str | None = None, days_ahead: int = 30) -> Any:
	"""List upcoming scheduled transactions through today + days_ahead (1-365). Expands recurring frequencies. Pass budget_id to target a specific budget."""
	return list_scheduled_transactions(_ctx, budget_id=budget_id, days_ahead=days_ahead)


@mcp.tool(name="project_account_balance")
def _project_account_balance(
	through_date: str,
	budget_id: str | None = None,
	account: str | None = None,
) -> Any:
	"""Project account balance(s) forward by applying scheduled transactions through through_date. Pass budget_id to target a specific budget. account (UUID or name) is optional; when omitted, projects all on-budget accounts. Returns per-account starting/ending/min balances and a below_zero flag."""
	return project_account_balance(
		_ctx, through_date=through_date, budget_id=budget_id, account=account,
	)


@mcp.tool(name="export_transactions")
def _export_transactions(
	start_date: str,
	end_date: str,
	budget_id: str | None = None,
	account: str | None = None,
	category: str | None = None,
	expand_splits: bool = False,
	fields: list[str] | None = None,
	format: str = "csv",
) -> Any:
	"""Export transactions in a date range (start_date to end_date) to a file on disk. format selects 'csv' or 'json'. Pass budget_id to target a specific budget. Filter by account (UUID or name) or category (UUID or name). expand_splits=true emits one row per split leg. fields selects which columns to include. Returns a path and preview; file contents never enter conversation context. Use for charting / bulk analysis. For sums in downstream code, use the amount_milliunits (int) column to avoid float drift."""
	return export_transactions(
		_ctx,
		start_date=start_date,
		end_date=end_date,
		budget_id=budget_id,
		account=account,
		category=category,
		expand_splits=expand_splits,
		fields=fields,
		format=format,
	)


@mcp.tool(name="refresh_budget_cache")
def _refresh_budget_cache(budget_id: str | None = None) -> Any:
	"""Drop cached data for one budget so the next tool call refetches fresh. Pass `budget_id` to clear a specific budget; omit to use the server default (YNAB_DEFAULT_BUDGET_ID). Call this when the user says they just edited the budget in the YNAB web app, or when a query looks implausibly stale."""
	return refresh_budget_cache(_ctx, budget_id=budget_id)


def main() -> None:
	if _ctx.cfg.transport == "http":
		mcp.run(
			transport="http",
			host=_ctx.cfg.http_host,
			port=_ctx.cfg.http_port,
		)
	else:
		mcp.run(transport="stdio")


if __name__ == "__main__":
	main()
