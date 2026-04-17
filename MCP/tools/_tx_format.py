"""Shared row formatter for tool outputs that return transactions."""

from __future__ import annotations

from typing import Any

from formatting import format_currency


def format_transaction_row(raw: dict[str, Any]) -> dict[str, Any]:
	"""Produce the display row shape used by find_last_transactions and
	search_transactions. `cleared` comes in as YNAB's string enum
	('cleared' | 'uncleared' | 'reconciled'); we collapse to bool
	(reconciled and cleared both => True)."""
	cleared_str = raw.get("cleared") or ""
	return {
		"date": raw.get("date"),
		"payee_name": raw.get("payee_name"),
		"memo": raw.get("memo"),
		"category_name": raw.get("category_name"),
		"account_name": raw.get("account_name"),
		"amount": format_currency(raw.get("amount")),
		"cleared": cleared_str in ("cleared", "reconciled"),
		"approved": bool(raw.get("approved")),
	}
