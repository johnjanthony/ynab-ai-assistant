"""Forecasting tools: list_scheduled_transactions, project_account_balance."""

from __future__ import annotations

from datetime import date, timedelta
from typing import Any

from config import resolve_budget_id
from formatting import format_currency, parse_date
from frequency import UnknownFrequencyError, expand_occurrences
from tools._context import ToolContext
from tools._errors import bad_input, error_from, missing_budget
from tools._resolve import resolve_account
from ynab_client import YNABError


# Account types where a negative balance is the normal state ("you owe this much"),
# not an overdraft risk. below_zero is suppressed for these.
_DEBT_ACCOUNT_TYPES = {
	"creditCard",
	"lineOfCredit",
	"mortgage",
	"autoLoan",
	"studentLoan",
	"medicalDebt",
	"personalLoan",
	"otherDebt",
}


def list_scheduled_transactions(
	ctx: ToolContext,
	budget_id: str | None = None,
	days_ahead: int = 30,
) -> Any:
	"""List upcoming scheduled transactions through today + days_ahead.

	Args:
	  budget_id: UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.
	  days_ahead: 1-365, default 30.

	Returns: list of {occurs_on, payee_name, category_name, account_name,
	amount, amount_milliunits, frequency, memo}, sorted by occurs_on asc."""
	if days_ahead < 1 or days_ahead > 365:
		return bad_input("days_ahead must be between 1 and 365", field="days_ahead")
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	try:
		scheduled = ctx.client.get_scheduled_transactions(bid)
	except YNABError as exc:
		return error_from(exc)

	today = date.today()
	through_date = today + timedelta(days=days_ahead)

	rows: list[dict[str, Any]] = []
	for sch in scheduled:
		if sch.get("deleted"):
			continue
		date_next_str = sch.get("date_next") or sch.get("date_first")
		if not date_next_str:
			continue
		try:
			date_next = date.fromisoformat(date_next_str)
		except ValueError:
			continue
		frequency = sch.get("frequency") or "never"
		try:
			occurrences = expand_occurrences(frequency, date_next, through_date)
		except UnknownFrequencyError:
			continue
		for occ in occurrences:
			if occ < today:
				continue
			rows.append({
				"occurs_on": occ.isoformat(),
				"payee_name": sch.get("payee_name"),
				"category_name": sch.get("category_name"),
				"account_name": sch.get("account_name"),
				"amount": format_currency(sch.get("amount")),
				"amount_milliunits": sch.get("amount") or 0,
				"frequency": frequency,
				"memo": sch.get("memo"),
			})

	rows.sort(key=lambda r: r["occurs_on"])
	return rows


def project_account_balance(
	ctx: ToolContext,
	through_date: str,
	budget_id: str | None = None,
	account: str | None = None,
) -> Any:
	"""Project account balance(s) forward by applying scheduled transactions.

	Args:
	  through_date: ISO YYYY-MM-DD. Project through this date inclusive.
	  budget_id: UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.
	  account: UUID or name substring. If omitted, projects all on-budget,
	           non-closed, non-deleted accounts.

	Returns: list of per-account projections with starting/ending/min balances,
	below_zero flag, and applied_transaction_count."""
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	try:
		through = parse_date(through_date)
	except Exception as exc:
		return bad_input(str(exc), field="through_date")
	through_d = date.fromisoformat(through)

	try:
		accounts_raw = ctx.client.get_accounts(bid)
		scheduled = ctx.client.get_scheduled_transactions(bid)
	except YNABError as exc:
		return error_from(exc)

	# Determine projected account set
	if account:
		r = resolve_account(account, bid, ctx.client)
		if r.error:
			return r.error
		projected_ids = {r.id}
	else:
		projected_ids = {
			a["id"] for a in accounts_raw
			if not a.get("closed") and not a.get("deleted") and a.get("on_budget")
		}

	if not projected_ids:
		return []

	# Starting balances per account
	account_meta = {a["id"]: a for a in accounts_raw if a.get("id") in projected_ids}
	balances: dict[str, int] = {aid: (account_meta[aid].get("balance") or 0) for aid in projected_ids}
	starting: dict[str, int] = dict(balances)
	min_balance: dict[str, int] = dict(balances)
	min_date: dict[str, str] = {aid: date.today().isoformat() for aid in projected_ids}
	below_zero_first: dict[str, str | None] = {aid: None for aid in projected_ids}
	applied: dict[str, int] = {aid: 0 for aid in projected_ids}

	# Collect occurrences that touch any projected account
	events: list[tuple[date, dict[str, Any]]] = []
	for sch in scheduled:
		if sch.get("deleted"):
			continue
		acct = sch.get("account_id")
		xfer = sch.get("transfer_account_id")
		if acct not in projected_ids and xfer not in projected_ids:
			continue
		date_next_str = sch.get("date_next") or sch.get("date_first")
		if not date_next_str:
			continue
		try:
			date_next = date.fromisoformat(date_next_str)
		except ValueError:
			continue
		frequency = sch.get("frequency") or "never"
		try:
			occurrences = expand_occurrences(frequency, date_next, through_d)
		except UnknownFrequencyError:
			continue
		for occ in occurrences:
			if occ < date.today():
				continue
			events.append((occ, sch))

	# Sort chronologically so min_balance and below_zero_first_date reflect the
	# earliest actual crossing, not whichever event happens to be processed first.
	events.sort(key=lambda ev: ev[0])
	for occ, sch in events:
		amount = sch.get("amount") or 0
		acct = sch.get("account_id")
		xfer = sch.get("transfer_account_id")
		iso = occ.isoformat()
		if acct in projected_ids:
			balances[acct] += amount
			applied[acct] += 1
			if balances[acct] < min_balance[acct]:
				min_balance[acct] = balances[acct]
				min_date[acct] = iso
			if balances[acct] < 0 and below_zero_first[acct] is None:
				below_zero_first[acct] = iso
		if xfer in projected_ids:
			balances[xfer] += -amount  # double-entry: source account loses `amount`, so transfer target gains the opposite sign
			applied[xfer] += 1
			if balances[xfer] < min_balance[xfer]:
				min_balance[xfer] = balances[xfer]
				min_date[xfer] = iso
			if balances[xfer] < 0 and below_zero_first[xfer] is None:
				below_zero_first[xfer] = iso

	rows = []
	for aid in projected_ids:
		a = account_meta[aid]
		is_debt = a.get("type") in _DEBT_ACCOUNT_TYPES
		# Debt accounts (credit cards, loans) have a naturally negative balance;
		# "below_zero" isn't a useful signal for them and would be misleading.
		below_zero = (not is_debt) and min_balance[aid] < 0
		rows.append({
			"account_id": aid,
			"account_name": a.get("name"),
			"starting_balance": format_currency(starting[aid]),
			"starting_balance_milliunits": starting[aid],
			"ending_balance": format_currency(balances[aid]),
			"ending_balance_milliunits": balances[aid],
			"min_balance": format_currency(min_balance[aid]),
			"min_balance_milliunits": min_balance[aid],
			"min_balance_date": min_date[aid],
			"below_zero": below_zero,
			"below_zero_first_date": below_zero_first[aid] if below_zero else None,
			"applied_transaction_count": applied[aid],
		})
	rows.sort(key=lambda r: r["account_name"] or "")
	return rows
