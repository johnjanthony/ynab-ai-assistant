"""Error-envelope helpers for tool functions.

Every tool catches YNABError / BadInputError at its boundary and returns
{"error": {...}} so the LLM sees structured, inspectable failures rather
than exceptions."""

from __future__ import annotations

from typing import Any

from formatting import BadInputError
from ynab_client import (
	InvalidTokenError,
	NotFoundError,
	RateLimitError,
	UpstreamError,
	YNABError,
)


def error_from(exc: Exception) -> dict[str, Any]:
	if isinstance(exc, BadInputError):
		return {"error": {"type": "BadInput", "message": str(exc)}}
	if isinstance(exc, InvalidTokenError):
		return {"error": {"type": "InvalidToken", "message": str(exc)}}
	if isinstance(exc, NotFoundError):
		return {"error": {"type": "NotFound", "message": str(exc)}}
	if isinstance(exc, RateLimitError):
		return {"error": {"type": "RateLimit", "message": str(exc)}}
	if isinstance(exc, (UpstreamError, YNABError)):
		return {"error": {"type": "UpstreamError", "message": str(exc)}}
	return {"error": {"type": "UpstreamError", "message": f"Unexpected error: {exc!r}"}}


def bad_input(message: str, *, field: str | None = None, candidates: list[str] | None = None) -> dict[str, Any]:
	"""Build a BadInput error dict directly (for validation issues that don't
	originate from a raised exception)."""
	err: dict[str, Any] = {"type": "BadInput", "message": message}
	if field is not None:
		err["field"] = field
	if candidates is not None:
		err["candidates"] = candidates
	return {"error": err}


def missing_budget() -> dict[str, Any]:
	return bad_input(
		"No budget_id was provided and YNAB_DEFAULT_BUDGET_ID is not set. "
		"Call list_budgets() to see available budgets, or set YNAB_DEFAULT_BUDGET_ID in the server env.",
		field="budget_id",
	)
