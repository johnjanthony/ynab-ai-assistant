"""Manual integration smoke test.

Run against a real YNAB Personal Access Token (via .env or env var).
NOT part of the pytest collection default. Invoke directly:

    cd c:/Work/YNAB_mcp
    YNAB_PERSONAL_TOKEN=<your-pat> YNAB_DEFAULT_BUDGET_ID=last-used python tests/smoke_test.py

Each tool is called once; the result shape is printed. Read-only, safe
to run. This is the primary confidence source for the project — unit
tests catch logic errors, this catches real API behavior differences.
"""

from __future__ import annotations

import sys
from datetime import date, timedelta

from config import Config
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


def section(title: str) -> None:
	print(f"\n===== {title} =====")


def show(result) -> None:
	import json
	s = json.dumps(result, indent=2, default=str)
	if len(s) > 2000:
		s = s[:2000] + "\n...(truncated)..."
	print(s)


def main() -> int:
	cfg = Config.from_env()
	client = YNABClient(token=cfg.token, timeout=cfg.request_timeout, cache_ttl=cfg.cache_ttl)
	ctx = ToolContext(client=client, cfg=cfg)

	section("list_budgets")
	budgets = list_budgets(ctx)
	show(budgets)

	section("list_accounts")
	show(list_accounts(ctx))

	section("list_categories")
	cats = list_categories(ctx)
	show({"group_count": len(cats.get("groups", [])), "first_group": cats["groups"][0] if cats.get("groups") else None})

	section("find_last_transactions")
	show(find_last_transactions(ctx, query="a", limit=3))

	section("search_transactions (last 30 days, limit 3)")
	thirty_ago = (date.today() - timedelta(days=30)).isoformat()
	today = date.today().isoformat()
	show(search_transactions(ctx, start_date=thirty_ago, end_date=today, limit=3))

	section("spending_summary (last 3 months by month)")
	three_months_ago = (date.today() - timedelta(days=90)).isoformat()
	show(spending_summary(ctx, start_date=three_months_ago, end_date=today, group_by="month"))

	section("get_month_budget (current)")
	show(get_month_budget(ctx, month="current"))

	section("list_scheduled_transactions (30d)")
	show(list_scheduled_transactions(ctx, days_ahead=30))

	section("project_account_balance (30d)")
	through = (date.today() + timedelta(days=30)).isoformat()
	show(project_account_balance(ctx, through_date=through))

	section("twiceAMonth verification")
	# If the user has any twiceAMonth scheduled transaction, its expansion
	# should show two dates per month. Print them for manual inspection.
	upcoming = list_scheduled_transactions(ctx, days_ahead=75)
	freq_counts: dict[str, int] = {}
	if isinstance(upcoming, list):
		for item in upcoming:
			f = item.get("frequency", "")
			freq_counts[f] = freq_counts.get(f, 0) + 1
		print(f"Frequency counts in next 75d: {freq_counts}")
		for item in upcoming:
			if item.get("frequency") == "twiceAMonth":
				print(f"  twiceAMonth hit: {item['occurs_on']} — {item.get('payee_name')}")

	section("export_transactions (last 30 days, CSV)")
	res = export_transactions(ctx, start_date=thirty_ago, end_date=today)
	show(res)

	section("refresh_budget_cache")
	show(refresh_budget_cache(ctx))

	print("\n✅ Smoke test complete.")
	return 0


if __name__ == "__main__":
	sys.exit(main())
