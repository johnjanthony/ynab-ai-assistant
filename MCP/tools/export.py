"""File-based bulk export of transactions.

Writes CSV or JSON to YNAB_EXPORT_DIR. Returns a small metadata dict —
transaction data never enters the LLM conversation context. Use this tool
for charting and bulk analysis; use search_transactions or spending_summary
for small in-context queries."""

from __future__ import annotations

import csv
import json
import os
import re
from pathlib import Path
from typing import Any

from config import resolve_budget_id
from formatting import parse_date
from tools._context import ToolContext
from tools._errors import bad_input, error_from, missing_budget
from tools._resolve import resolve_account, resolve_category
from ynab_client import YNABError


_DEFAULT_COLUMNS = [
	"date", "amount", "amount_milliunits", "payee_name",
	"category_name", "account_name", "memo", "cleared", "approved",
]

_MAX_ROWS = 10_000


def _sanitize_suffix(fragment: str) -> str:
	"""Reduce a filter value to a filesystem-safe fragment."""
	out = re.sub(r"[^A-Za-z0-9]+", "-", fragment).strip("-")
	return out[:30]


def _build_filename(
	budget_id: str,
	start: str,
	end: str,
	account_name: str | None,
	category_name: str | None,
	expand_splits: bool,
	ext: str,
) -> str:
	parts = [f"transactions_{budget_id[:8]}_{start}_{end}"]
	if account_name:
		parts.append(_sanitize_suffix(account_name))
	if category_name:
		parts.append(_sanitize_suffix(category_name))
	if expand_splits:
		parts.append("splits")
	return "_".join(parts) + "." + ext


def _build_rows(
	txns: list[dict[str, Any]],
	start: str,
	end: str,
	expand_splits: bool,
) -> list[dict[str, Any]]:
	rows: list[dict[str, Any]] = []
	for tx in txns:
		if tx.get("deleted"):
			continue
		d = tx.get("date", "")
		if d < start or d > end:
			continue
		subs = tx.get("subtransactions") or []
		# YNAB marks a split parent with category_name=="Split"; subtransactions carry the real categories.
		if expand_splits and subs and tx.get("category_name") == "Split":
			for sub in subs:
				if sub.get("deleted"):
					continue
				amt_mu = sub.get("amount") or 0
				rows.append({
					"date": d,
					"amount": round(amt_mu / 1000.0, 2),
					"amount_milliunits": amt_mu,
					"payee_name": tx.get("payee_name"),
					"category_name": sub.get("category_name"),
					"account_name": tx.get("account_name"),
					"memo": sub.get("memo") or tx.get("memo"),
					"cleared": (tx.get("cleared") in ("cleared", "reconciled")),
					"approved": bool(tx.get("approved")),
					"is_subtransaction": True,
				})
		else:
			amt_mu = tx.get("amount") or 0
			rows.append({
				"date": d,
				"amount": round(amt_mu / 1000.0, 2),
				"amount_milliunits": amt_mu,
				"payee_name": tx.get("payee_name"),
				"category_name": tx.get("category_name"),
				"account_name": tx.get("account_name"),
				"memo": tx.get("memo"),
				"cleared": (tx.get("cleared") in ("cleared", "reconciled")),
				"approved": bool(tx.get("approved")),
				"is_subtransaction": False,
			})
	return rows


def _project_columns(rows: list[dict[str, Any]], columns: list[str]) -> list[dict[str, Any]]:
	return [{col: row.get(col) for col in columns} for row in rows]


def _write_csv(path: Path, columns: list[str], rows: list[dict[str, Any]]) -> None:
	with open(path, "w", newline="", encoding="utf-8") as fh:
		writer = csv.DictWriter(fh, fieldnames=columns, lineterminator="\r\n")
		writer.writeheader()
		for row in rows:
			# CSV has no bool type; emit lowercase true/false for interoperability with pandas/Excel
			serialized = {}
			for col in columns:
				v = row.get(col)
				if isinstance(v, bool):
					serialized[col] = "true" if v else "false"
				elif v is None:
					serialized[col] = ""
				else:
					serialized[col] = v
			writer.writerow(serialized)


def _write_json(path: Path, rows: list[dict[str, Any]]) -> None:
	with open(path, "w", encoding="utf-8") as fh:
		json.dump(rows, fh, ensure_ascii=False, indent=2)


def export_transactions(
	ctx: ToolContext,
	start_date: str,
	end_date: str,
	budget_id: str | None = None,
	account: str | None = None,
	category: str | None = None,
	expand_splits: bool = False,
	fields: list[str] | None = None,
	format: str = "csv",
) -> Any:
	"""Export transactions in a date range to a CSV or JSON file on disk.

	Args:
	  start_date, end_date: ISO YYYY-MM-DD range (inclusive). Both required.
	  budget_id: UUID or 'last-used'; defaults to YNAB_DEFAULT_BUDGET_ID.
	  account: UUID or name substring; routes to account endpoint.
	  category: UUID or name substring; routes to category endpoint.
	  expand_splits: unpack subtransactions into individual rows.
	  fields: optional column projection.
	  format: 'csv' (default) or 'json'.

	Returns: {path, format, count, truncated, file_size_bytes, columns,
	first_row_preview}. Use amount_milliunits (int) for downstream sums."""
	if format not in ("csv", "json"):
		return bad_input("format must be 'csv' or 'json'", field="format")
	bid = resolve_budget_id(budget_id, ctx.cfg)
	if not bid:
		return missing_budget()
	try:
		start = parse_date(start_date)
		end = parse_date(end_date)
	except Exception as exc:
		return bad_input(str(exc), field="start_date")
	if end < start:
		return bad_input("end_date must be >= start_date", field="end_date")

	account_id = None
	account_name: str | None = None
	category_id = None
	category_name: str | None = None
	if account:
		r = resolve_account(account, bid, ctx.client)
		if r.error:
			return r.error
		account_id = r.id
		account_name = r.name or account
	if category:
		r = resolve_category(category, bid, ctx.client)
		if r.error:
			return r.error
		category_id = r.id
		category_name = r.name or category

	try:
		if account_id:
			raw = ctx.client.get_account_transactions(bid, account_id, start)
		elif category_id:
			raw = ctx.client.get_category_transactions(bid, category_id, start)
		else:
			raw = ctx.client.get_transactions_since(bid, start)
	except YNABError as exc:
		return error_from(exc)

	rows = _build_rows(raw, start, end, expand_splits)
	rows.sort(key=lambda r: r["date"])
	truncated = len(rows) > _MAX_ROWS
	if truncated:
		rows = rows[:_MAX_ROWS]

	# Column set
	base_cols = list(_DEFAULT_COLUMNS)
	if expand_splits:
		base_cols.append("is_subtransaction")
	if fields:
		invalid = [f for f in fields if f not in base_cols]
		if invalid:
			return bad_input(
				f"Unknown field(s): {invalid}. Available: {base_cols}",
				field="fields", candidates=base_cols,
			)
		columns = list(fields)
	else:
		columns = base_cols

	# Resolve export directory (sanitize — writes restricted to this tree)
	export_dir = Path(ctx.cfg.export_dir).expanduser().resolve()
	export_dir.mkdir(parents=True, exist_ok=True)
	filename = _build_filename(bid, start, end, account_name, category_name, expand_splits, format)
	full_path = (export_dir / filename).resolve()
	# Path-safety assertion: full_path must live under export_dir
	if export_dir not in full_path.parents and full_path != export_dir:
		# Shouldn't happen with our filename rules, but defensive
		return bad_input("resolved export path escapes YNAB_EXPORT_DIR", field="path")

	projected = _project_columns(rows, columns)

	if format == "csv":
		_write_csv(full_path, columns, projected)
	else:
		_write_json(full_path, projected)

	return {
		"path": str(full_path),
		"format": format,
		"count": len(rows),
		"truncated": truncated,
		"file_size_bytes": os.path.getsize(full_path),
		"columns": columns,
		"first_row_preview": projected[0] if projected else None,
	}
