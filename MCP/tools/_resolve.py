"""Name-or-id resolver for account / category tool arguments.

Accepts either a UUID (passthrough) or a case-insensitive name substring.
Resolves against cached list_accounts / list_categories results. Returns
a ResolveResult carrying either the id or a BadInput error dict ready
to return from the tool."""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Any

from tools._errors import bad_input


_UUID_RE = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", re.IGNORECASE)

_SYSTEM_CATEGORY_GROUPS = {"Credit Card Payments", "Internal Master Category", "Hidden Categories"}


@dataclass(frozen=True)
class ResolveResult:
	id: str | None
	name: str | None = None
	error: dict[str, Any] | None = None


def _looks_like_uuid(value: str) -> bool:
	return bool(_UUID_RE.match(value))


def _match_name(needle: str, candidates: list[tuple[str, str]]) -> list[tuple[str, str]]:
	"""Return (id, name) pairs whose name contains `needle` (case-insensitive)."""
	lower = needle.lower()
	return [(cid, name) for cid, name in candidates if lower in name.lower()]


def resolve_account(value: str, budget_id: str, client) -> ResolveResult:
	"""Resolve an account argument (UUID or name substring)."""
	if _looks_like_uuid(value):
		return ResolveResult(id=value)
	accounts = [
		(a["id"], a["name"])
		for a in client.get_accounts(budget_id)
		if not a.get("closed") and not a.get("deleted")
	]
	# Exact ID match (handles non-standard/short IDs in tests and real usage)
	for aid, aname in accounts:
		if aid == value:
			return ResolveResult(id=aid, name=aname)
	matches = _match_name(value, accounts)
	if len(matches) == 1:
		return ResolveResult(id=matches[0][0], name=matches[0][1])
	return ResolveResult(
		id=None,
		error=bad_input(
			f"Account {value!r} matched {len(matches)} accounts." if matches
			else f"No account matched {value!r}.",
			field="account",
			candidates=[name for _cid, name in (matches or accounts)][:10],
		),
	)


def resolve_category(value: str, budget_id: str, client) -> ResolveResult:
	"""Resolve a category argument (UUID or name substring). Flattens category
	groups, skipping deleted/hidden groups and categories and the three system
	groups (Credit Card Payments, Internal Master Category, Hidden Categories)."""
	if _looks_like_uuid(value):
		return ResolveResult(id=value)
	categories: list[tuple[str, str]] = []
	for group in client.get_categories(budget_id):
		if group.get("deleted") or group.get("hidden"):
			continue
		if group.get("name") in _SYSTEM_CATEGORY_GROUPS:
			continue
		for cat in group.get("categories", []):
			if cat.get("deleted") or cat.get("hidden"):
				continue
			categories.append((cat["id"], cat["name"]))
	# Exact ID match (handles non-standard/short IDs in tests and real usage)
	for cid, cname in categories:
		if cid == value:
			return ResolveResult(id=cid, name=cname)
	matches = _match_name(value, categories)
	if len(matches) == 1:
		return ResolveResult(id=matches[0][0], name=matches[0][1])
	return ResolveResult(
		id=None,
		error=bad_input(
			f"Category {value!r} matched {len(matches)} categories." if matches
			else f"No category matched {value!r}.",
			field="category",
			candidates=[name for _cid, name in (matches or categories)][:10],
		),
	)
