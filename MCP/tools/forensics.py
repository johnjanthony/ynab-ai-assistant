"""Forensics tools: find_last_transactions, search_transactions,
spending_summary, get_month_budget."""

from __future__ import annotations

from datetime import date, timedelta
from typing import Any

from config import resolve_budget_id
from tools._context import ToolContext
from tools._errors import bad_input, error_from, missing_budget
from tools._tx_format import format_transaction_row
from ynab_client import YNABError


def _matches_query(tx: dict[str, Any], needle: str) -> bool:
	needle_lower = needle.lower()
	for field in ("payee_name", "memo", "category_name"):
		value = tx.get(field)
		if value and needle_lower in value.lower():
			return True
	return False


def find_last_transactions(
	ctx: ToolContext,
	query: str,
	budget_id: str | None = None,
	limit: int = 5,
) -> Any:
	"""Return the most recent transactions whose payee_name, memo, or
	category_name contains `query` (case-insensitive). Searches the last
	365 days; widens to 3 years once if no hits.

	Args:
	  query: substring to match; required, non-empty.
	  budget_id: UUID or "last-used"; defaults to YNAB_DEFAULT_BUDGET_ID.
	  limit: 1-50, default 5.

	Returns: list of transaction rows (date, payee_name, memo, category_name,
	account_name, amount, cleared, approved), sorted date-descending."""
	if not query or not query.strip():
		return bad_input("query must be a non-empty string", field="query")
	if limit < 1 or limit > 50:
		return bad_input("limit must be between 1 and 50", field="limit")
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()

	def _fetch_and_match(lookback_days: int) -> list[dict[str, Any]]:
		since = (date.today() - timedelta(days=lookback_days)).isoformat()
		txns = ctx.client.get_transactions_since(bid, since)
		hits = [t for t in txns if not t.get("deleted") and _matches_query(t, query)]
		return hits

	try:
		hits = _fetch_and_match(365)
		if not hits:
			hits = _fetch_and_match(365 * 3)
	except YNABError as exc:
		return error_from(exc)

	hits.sort(key=lambda t: (t.get("date", ""), abs(t.get("amount") or 0)), reverse=True)
	return [format_transaction_row(t) for t in hits[:limit]]


from formatting import format_currency, parse_date, parse_month


# YNAB stores the ready-to-assign and deferred-income categories under the hidden
# "Internal Master Category" group (not a group whose name matches), so group-name
# matching misses them. Match the well-known income CATEGORY names directly.
_INCOME_CATEGORY_NAMES = {
	"Inflow: Ready to Assign",
	"Inflow: For Next Month",   # pre-nYNAB budget convention
}


def _income_category_ids(category_groups: list[dict[str, Any]]) -> set[str]:
	ids: set[str] = set()
	for group in category_groups:
		for cat in group.get("categories", []):
			if cat.get("name") in _INCOME_CATEGORY_NAMES and cat.get("id"):
				ids.add(cat["id"])
	return ids


def _validate_date_range(start_date: str | None, end_date: str | None, filter_month: str | None) -> tuple[str, str] | dict[str, Any]:
	"""Returns (start, end) or an error dict. `filter_month` overrides start/end."""
	if filter_month:
		import re
		if not re.match(r"^\d{4}-\d{2}$", filter_month):
			return bad_input("filter_month must be YYYY-MM", field="filter_month")
		year, month = filter_month.split("-")
		start = f"{year}-{month}-01"
		# Compute last day of month using monthrange
		import calendar
		last_day = calendar.monthrange(int(year), int(month))[1]
		end = f"{year}-{month}-{last_day:02d}"
		return (start, end)
	if not start_date or not end_date:
		return bad_input("start_date and end_date are required (unless filter_month is given)", field="start_date")
	try:
		start = parse_date(start_date)
		end = parse_date(end_date)
	except Exception as exc:  # BadInputError from parse_date
		return bad_input(str(exc), field="start_date" if "start" in str(exc).lower() else "end_date")
	if start > end:
		return bad_input("start_date must be <= end_date", field="start_date")
	return (start, end)


def spending_summary(
	ctx: ToolContext,
	start_date: str | None = None,
	end_date: str | None = None,
	group_by: str = "category",
	budget_id: str | None = None,
	filter_category: str | None = None,
	filter_payee: str | None = None,
	filter_month: str | None = None,
) -> Any:
	"""Aggregate spending over a date range.

	Args:
	  start_date, end_date: ISO YYYY-MM-DD. Required unless filter_month is set.
	  group_by: 'category' | 'payee' | 'month'. Default 'category'.
	  budget_id: UUID or "last-used"; defaults to YNAB_DEFAULT_BUDGET_ID.
	  filter_category, filter_payee: optional substring matches (case-insensitive). Scope the aggregation. filter_category matches at the atomic-unit level: for split transactions, only sub-transactions whose category_name matches contribute. filter_payee matches at the parent level (subtransactions inherit parent payee, so the parent-level filter keeps/drops all subs together).
	  filter_month: YYYY-MM shortcut; overrides start_date/end_date.

	Returns: {group_by, start_date, end_date, rows, grand_total, grand_total_milliunits,
	inflow_total, inflow_total_milliunits}."""
	if group_by not in ("category", "payee", "month"):
		return bad_input("group_by must be 'category', 'payee', or 'month'", field="group_by")
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	rng = _validate_date_range(start_date, end_date, filter_month)
	if isinstance(rng, dict):
		return rng
	start, end = rng

	try:
		all_txns = ctx.client.get_transactions_since(bid, start)
		category_groups = ctx.client.get_categories(bid)
	except YNABError as exc:
		return error_from(exc)

	income_ids = _income_category_ids(category_groups)

	# Filter by date range (end) and drop deleted / transfers
	in_range: list[dict[str, Any]] = []
	for tx in all_txns:
		if tx.get("deleted"):
			continue
		if tx.get("transfer_account_id"):
			continue
		txn_date = tx.get("date", "")
		if not (start <= txn_date <= end):
			continue
		in_range.append(tx)

	# filter_payee applies at the parent level: subtransactions inherit parent's payee,
	# so filtering the parent keeps/drops all subs together. filter_category moves
	# into the per-unit attribution (below) so split parents contribute only their
	# matching subs instead of being dropped wholesale.
	if filter_payee:
		fp = filter_payee.lower()
		in_range = [t for t in in_range if (t.get("payee_name") or "").lower().find(fp) >= 0]

	# Build rows, grand_total, inflow_total — all in milliunits
	rows: dict[str, dict[str, Any]] = {}
	grand_mu = 0
	inflow_mu = 0

	for tx in in_range:
		cat_id = tx.get("category_id")
		amount = tx.get("amount") or 0
		# Income goes to inflow_total
		if cat_id in income_ids:
			inflow_mu += amount
			continue
		# Contribution to a group row. filter_category is applied at the
		# attribution level (not at tx selection) so split parents can
		# contribute only their matching subtransactions.
		if group_by == "month":
			key = (tx.get("date") or "")[:7]
			units = _attribute_parent(tx, key, "month", filter_category)
		elif group_by == "payee":
			units = _attribute_children(tx, group_by, filter_category)
		else:  # category
			units = _attribute_children(tx, group_by, filter_category)

		for group_key, signed_amount in units:
			if not group_key:
				if group_by == "category":
					group_key = "(Uncategorized)"
				elif group_by == "payee":
					group_key = "(No Payee)"
				# For group_by='month', a missing key means bad data; skip
				else:
					continue
			row = rows.setdefault(group_key, {"key": group_key, "total_milliunits": 0, "count": 0})
			row["total_milliunits"] += signed_amount  # YNAB sign: negative=outflow
			row["count"] += 1
			grand_mu += signed_amount

	# Flip signs for display: YNAB stores outflows as negative milliunits,
	# but callers expect outflow-positive (spend $10 → show $10, not -$10).
	out_rows = []
	for key, row in rows.items():
		display_mu = -row["total_milliunits"]
		out_rows.append({
			"key": key,
			"total": format_currency(display_mu),
			"total_milliunits": display_mu,
			"count": row["count"],
		})
	if group_by == "month":
		out_rows.sort(key=lambda r: r["key"])
	else:
		out_rows.sort(key=lambda r: r["total_milliunits"], reverse=True)

	grand_display_mu = -grand_mu
	return {
		"group_by": group_by,
		"start_date": start,
		"end_date": end,
		"rows": out_rows,
		"grand_total": format_currency(grand_display_mu),
		"grand_total_milliunits": grand_display_mu,
		"inflow_total": format_currency(inflow_mu),
		"inflow_total_milliunits": inflow_mu,
	}


def _attribute_parent(
	tx: dict[str, Any],
	key: str,
	group_by: str,
	filter_category: str | None = None,
) -> list[tuple[str, int]]:
	"""Single (key, amount) unit for group_by='month'. Splits collapse to
	parent amount unless filter_category is given, in which case only the
	sum of matching-subtransaction amounts is returned (so a Target split
	with $90 groceries + $50 household yields only $90 when filter_category
	is 'Groceries'). One transaction = one unit = count of 1 in either case."""
	needle = filter_category.lower() if filter_category else None
	subs = tx.get("subtransactions") or []

	if subs and tx.get("category_name") == "Split":
		if needle is None:
			return [(key, tx.get("amount") or 0)]
		matching_amount = 0
		for sub in subs:
			if sub.get("deleted"):
				continue
			if needle in (sub.get("category_name") or "").lower():
				matching_amount += sub.get("amount") or 0
		if matching_amount == 0:
			return []
		return [(key, matching_amount)]

	# Non-split
	if needle is not None:
		parent_cat = tx.get("category_name") or ""
		if needle not in parent_cat.lower():
			return []
	return [(key, tx.get("amount") or 0)]


def _attribute_children(
	tx: dict[str, Any],
	group_by: str,
	filter_category: str | None = None,
) -> list[tuple[str, int]]:
	"""Return (key, signed_milliunit_amount) units for a transaction under
	group_by='category' or 'payee'.

	Splits are expanded to one unit per non-deleted subtransaction. When
	`filter_category` is provided, only units whose underlying category
	matches (case-insensitive substring) are emitted — so asking for
	'Groceries' on a Target split that contains Groceries + Household
	subtransactions returns only the grocery sub's contribution."""
	needle = filter_category.lower() if filter_category else None
	subs = tx.get("subtransactions") or []

	if subs and tx.get("category_name") == "Split":
		units: list[tuple[str, int]] = []
		for sub in subs:
			if sub.get("deleted"):
				continue
			sub_cat = sub.get("category_name") or ""
			if needle and needle not in sub_cat.lower():
				continue
			if group_by == "category":
				k = sub_cat
			else:  # payee
				# Subtransactions inherit parent's payee_name (per spec).
				k = tx.get("payee_name") or ""
			units.append((k, sub.get("amount") or 0))
		return units

	# Non-split: single parent-level unit
	parent_cat = tx.get("category_name") or ""
	if needle and needle not in parent_cat.lower():
		return []
	if group_by == "category":
		k = parent_cat
	else:
		k = tx.get("payee_name") or ""
	return [(k, tx.get("amount") or 0)]


from tools._resolve import resolve_account, resolve_category


# Groups hidden from the monthly budget view. Keep Credit Card Payments (user-relevant)
# but drop Internal Master Category (system-internal metadata categories).
_MONTH_VIEW_SKIP_GROUPS = {"Internal Master Category"}


def get_month_budget(
	ctx: ToolContext,
	month: str,
	budget_id: str | None = None,
) -> Any:
	"""Retrospective budget-vs-actual for a specific month.

	Args:
	  month: 'YYYY-MM', 'YYYY-MM-01', or 'current'.
	  budget_id: UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.

	Returns: {month, income, budgeted, activity, to_be_budgeted, age_of_money,
	categories: [{name, group, budgeted, activity, balance, overdrawn}]}."""
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	try:
		normalized = parse_month(month)
	except Exception as exc:
		return bad_input(str(exc), field="month")
	try:
		raw = ctx.client.get_month(bid, normalized)
	except YNABError as exc:
		return error_from(exc)

	cats_out = []
	for cat in raw.get("categories", []):
		if cat.get("deleted") or cat.get("hidden"):
			continue
		if cat.get("category_group_name") in _MONTH_VIEW_SKIP_GROUPS:
			continue
		balance_mu = cat.get("balance") or 0
		cats_out.append({
			"name": cat.get("name"),
			"group": cat.get("category_group_name"),
			"budgeted": format_currency(cat.get("budgeted")),
			"activity": format_currency(cat.get("activity")),
			"balance": format_currency(balance_mu),
			"overdrawn": balance_mu < 0,
		})
	return {
		"month": raw.get("month"),
		"income": format_currency(raw.get("income")),
		"budgeted": format_currency(raw.get("budgeted")),
		"activity": format_currency(raw.get("activity")),
		"to_be_budgeted": format_currency(raw.get("to_be_budgeted")),
		"age_of_money": raw.get("age_of_money"),
		"categories": cats_out,
	}


def search_transactions(
	ctx: ToolContext,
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
	"""Structured transaction search with optional filters.

	Args:
	  query: substring matched across payee_name / memo / category_name.
	  start_date, end_date: ISO YYYY-MM-DD window.
	  account: UUID or name substring; routes to /accounts/{id}/transactions.
	  category: UUID or name substring; routes to /categories/{id}/transactions.
	  min_amount, max_amount: whole currency units; compared against magnitude.
	  limit: 1-200, default 50."""
	if limit < 1 or limit > 200:
		return bad_input("limit must be between 1 and 200", field="limit")
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	# start_date is required (we always need `since_date` on YNAB's endpoints);
	# default to 365 days back if omitted
	if not start_date:
		start_date = (date.today() - timedelta(days=365)).isoformat()
	try:
		start = parse_date(start_date)
	except Exception as exc:
		return bad_input(str(exc), field="start_date")
	end = end_date
	if end is not None:
		try:
			end = parse_date(end)
		except Exception as exc:
			return bad_input(str(exc), field="end_date")
		if end < start:
			return bad_input("end_date must be >= start_date", field="end_date")

	account_id = None
	category_id = None
	if account:
		r = resolve_account(account, bid, ctx.client)
		if r.error:
			return r.error
		account_id = r.id
	if category:
		r = resolve_category(category, bid, ctx.client)
		if r.error:
			return r.error
		category_id = r.id

	try:
		if account_id:
			raw = ctx.client.get_account_transactions(bid, account_id, start)
		elif category_id:
			raw = ctx.client.get_category_transactions(bid, category_id, start)
		else:
			raw = ctx.client.get_transactions_since(bid, start)
	except YNABError as exc:
		return error_from(exc)

	# Client-side filters
	min_mu = None if min_amount is None else int(round(min_amount * 1000))
	max_mu = None if max_amount is None else int(round(max_amount * 1000))
	needle = (query or "").strip().lower()

	hits: list[dict[str, Any]] = []
	for tx in raw:
		if tx.get("deleted"):
			continue
		txn_date = tx.get("date", "")
		if txn_date < start:
			continue
		if end and txn_date > end:
			continue
		magnitude = abs(tx.get("amount") or 0)
		if min_mu is not None and magnitude < min_mu:
			continue
		if max_mu is not None and magnitude > max_mu:
			continue
		if needle:
			haystacks = [tx.get("payee_name"), tx.get("memo"), tx.get("category_name")]
			if not any(h and needle in h.lower() for h in haystacks):
				continue
		hits.append(tx)

	hits.sort(key=lambda t: t.get("date", ""), reverse=True)
	return [format_transaction_row(t) for t in hits[:limit]]
