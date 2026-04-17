"""Cache-management tool: refresh_budget_cache."""

from __future__ import annotations

from typing import Any

from config import resolve_budget_id
from tools._context import ToolContext
from tools._errors import missing_budget


def refresh_budget_cache(ctx: ToolContext, budget_id: str | None = None) -> Any:
	"""Drop all cached data for the given budget. Makes no HTTP calls — the
	next tool call that needs data will refetch fresh on cache miss.

	Args:
	  budget_id: UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.

	Returns: {budget_id, cleared: [entity_type_families...]}. Use this when
	the user says they just edited the budget in the web app or when a
	query result looks implausibly stale."""
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	cleared = ctx.client.clear_budget_cache(bid)
	return {"budget_id": bid, "cleared": cleared}
