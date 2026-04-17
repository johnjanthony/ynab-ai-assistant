"""Discovery tools: list_budgets, list_accounts, list_categories."""

from __future__ import annotations

from typing import Any

from config import resolve_budget_id
from formatting import format_currency
from tools._context import ToolContext
from tools._errors import error_from, missing_budget
from ynab_client import YNABError


_SYSTEM_CATEGORY_GROUPS = {"Credit Card Payments", "Internal Master Category", "Hidden Categories"}


def list_budgets(ctx: ToolContext) -> list[dict[str, Any]]:
	"""Return all budgets the Personal Access Token can see.

	Args: (none)

	Returns: list of {id, name, last_modified_on, currency_iso_code}. Call
	this once per session if you don't know the user's budget; subsequent
	tool calls can use budget_id or the server's default."""
	try:
		budgets = ctx.client.get_budgets()
	except YNABError as exc:
		return error_from(exc)  # type: ignore[return-value]
	return [
		{
			"id": b.get("id"),
			"name": b.get("name"),
			"last_modified_on": b.get("last_modified_on"),
			"currency_iso_code": (b.get("currency_format") or {}).get("iso_code"),
		}
		for b in budgets
	]


def list_accounts(ctx: ToolContext, budget_id: str | None = None, include_closed: bool = False) -> Any:
	"""List accounts in a budget.

	Args:
	  budget_id: UUID or "last-used". Defaults to the server's YNAB_DEFAULT_BUDGET_ID.
	  include_closed: when True, include closed accounts. Default False.

	Returns: list of {id, name, type, on_budget, closed, balance, cleared_balance, uncleared_balance}."""
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	try:
		raw = ctx.client.get_accounts(bid)
	except YNABError as exc:
		return error_from(exc)
	out = []
	for a in raw:
		if a.get("deleted"):
			continue
		if a.get("closed") and not include_closed:
			continue
		out.append({
			"id": a.get("id"),
			"name": a.get("name"),
			"type": a.get("type"),
			"on_budget": a.get("on_budget", True),
			"closed": a.get("closed", False),
			"balance": format_currency(a.get("balance")),
			"cleared_balance": format_currency(a.get("cleared_balance")),
			"uncleared_balance": format_currency(a.get("uncleared_balance")),
		})
	return out


def list_categories(ctx: ToolContext, budget_id: str | None = None) -> Any:
	"""List category groups and categories for the current month.

	Args:
	  budget_id: UUID or "last-used". Defaults to YNAB_DEFAULT_BUDGET_ID.

	Returns: {"groups": [{"group_name": str, "categories": [...]}]} where each
	category has id, name, budgeted, activity, balance, balance_milliunits, overdrawn."""
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	try:
		raw_groups = ctx.client.get_categories(bid)
	except YNABError as exc:
		return error_from(exc)
	groups_out = []
	for group in raw_groups:
		if group.get("deleted") or group.get("hidden"):
			continue
		if group.get("name") in _SYSTEM_CATEGORY_GROUPS:
			continue
		cats_out = []
		for cat in group.get("categories", []):
			if cat.get("deleted") or cat.get("hidden"):
				continue
			balance_mu = cat.get("balance") or 0
			cats_out.append({
				"id": cat.get("id"),
				"name": cat.get("name"),
				"budgeted": format_currency(cat.get("budgeted")),
				"activity": format_currency(cat.get("activity")),
				"balance": format_currency(balance_mu),
				"balance_milliunits": balance_mu,
				"overdrawn": balance_mu < 0,
			})
		if cats_out:
			groups_out.append({"group_name": group.get("name"), "categories": cats_out})
	return {"groups": groups_out}
