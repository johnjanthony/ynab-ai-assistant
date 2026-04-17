"""Thin typed HTTP client over the YNAB v1 REST API.

Owns the requests.Session (with Bearer auth), translates HTTP failures
into typed exceptions, and unwraps the `data` envelope. Includes a
per-key TTL cache and exponential-backoff retry on 429/5xx responses.
"""

from __future__ import annotations

import time
from typing import Any

import requests


YNAB_API_BASE = "https://api.ynab.com/v1"


class YNABError(Exception):
	"""Base class for all YNAB client errors."""


class InvalidTokenError(YNABError):
	"""HTTP 401."""


class NotFoundError(YNABError):
	"""HTTP 404 (budget, month, account, category)."""


class RateLimitError(YNABError):
	"""HTTP 429 after retries exhausted."""


class UpstreamError(YNABError):
	"""HTTP 5xx, 403 (subscription/permission), or transport error."""


def _ynab_detail(body: dict[str, Any] | None) -> str:
	if isinstance(body, dict):
		err = body.get("error") or {}
		return err.get("detail") or err.get("name") or ""
	return ""


_KEY_FAMILY_MAP = {
	"accounts": "accounts",
	"categories": "categories",
	"scheduled_transactions": "scheduled_transactions",
	"transactions": "transactions",
	"account_transactions": "transactions",
	"category_transactions": "transactions",
}


def _family_of(key_prefix: str) -> str:
	return _KEY_FAMILY_MAP.get(key_prefix, key_prefix)


class YNABClient:
	def __init__(self, token: str, timeout: float = 30.0, retries: int = 3, cache_ttl: int = 300) -> None:
		self._timeout = timeout
		self._retries = retries
		self._cache_ttl = cache_ttl
		self._cache: dict[tuple, tuple[Any, float]] = {}
		self._session = requests.Session()
		self._session.headers.update({
			"Authorization": f"Bearer {token}",
			"Accept": "application/json",
		})

	def _get(self, path: str, params: dict[str, Any] | None = None) -> dict[str, Any]:
		url = f"{YNAB_API_BASE}{path}"
		response = self._request_with_retry(url, params)
		body: dict[str, Any] = {}
		try:
			body = response.json() or {}
		except ValueError:
			pass

		# Error checks ordered specificity-first: 401/404/429 before the generic 5xx/non-2xx catch,
		# so more-specific exceptions are never swallowed by the UpstreamError fallback.
		status = response.status_code
		if status == 401:
			raise InvalidTokenError(f"YNAB rejected the token: {_ynab_detail(body) or 'unauthorized'}")
		if status == 404:
			raise NotFoundError(f"YNAB resource not found at {path}: {_ynab_detail(body) or 'not_found'}")
		if status == 429:
			raise RateLimitError(f"Rate limited by YNAB on {path}")
		if status == 403 or 500 <= status < 600:
			raise UpstreamError(
				f"YNAB returned {status} on {path}: {_ynab_detail(body) or 'upstream_error'}"
			)
		if not 200 <= status < 300:
			raise UpstreamError(f"Unexpected {status} on {path}")

		data = body.get("data")
		if not isinstance(data, dict):
			raise UpstreamError(f"Unexpected response shape from {path}: missing 'data' object")
		return data

	_RETRYABLE_STATUSES = {429, 500, 502, 503, 504}

	def _request_with_retry(self, url: str, params: dict[str, Any] | None):
		"""GET with exponential backoff on 429 and 5xx. Returns the last
		response object (so the caller can still inspect status and body
		for final error translation)."""
		import random
		last_response = None
		for attempt in range(self._retries):
			try:
				response = self._session.get(url, params=params, timeout=self._timeout)
			except requests.RequestException as exc:
				raise UpstreamError(f"Network error calling {url}: {exc}") from exc
			last_response = response
			if response.status_code not in self._RETRYABLE_STATUSES:
				return response
			if attempt == self._retries - 1:
				return response
			retry_after = response.headers.get("Retry-After") if response.headers else None
			if retry_after:
				try:
					delay = float(retry_after)
					# Respect the server's stated wait time exactly; jitter would only shorten it, which defeats the purpose.
				except ValueError:
					delay = 2 ** attempt
			else:
				delay = (2 ** attempt) + random.random() * 0.5
			time.sleep(delay)
		return last_response

	# --- cache plumbing ---

	def _cache_get(self, key: tuple) -> Any | None:
		entry = self._cache.get(key)
		if entry is None:
			return None
		payload, fetched_at = entry
		if time.monotonic() - fetched_at >= self._cache_ttl:
			del self._cache[key]
			return None
		return payload

	def _cache_put(self, key: tuple, payload: Any) -> None:
		self._cache[key] = (payload, time.monotonic())

	def _cache_put_at(self, key: tuple, payload: Any, fetched_at: float) -> None:
		"""Cache a value with a caller-supplied fetched_at timestamp, so that
		a derived/filtered entry inherits its source entry's effective age
		rather than getting a fresh TTL window."""
		self._cache[key] = (payload, fetched_at)

	def _invalidate_budget(self, budget_id: str) -> list[str]:
		entity_types_cleared: set[str] = set()
		for key in list(self._cache.keys()):
			if len(key) >= 2 and key[1] == budget_id:
				entity_types_cleared.add(_family_of(key[0]))
				del self._cache[key]
		return sorted(entity_types_cleared)

	def clear_budget_cache(self, budget_id: str) -> list[str]:
		"""Manual cache clear. Returns the broad entity-type families that had
		entries before clearing (e.g. ['accounts', 'transactions'])."""
		return self._invalidate_budget(budget_id)

	# --- endpoint wrappers ---

	def get_budgets(self) -> list[dict[str, Any]]:
		data = self._get("/budgets")
		return list(data.get("budgets", []))

	def get_budget(self, budget_id: str) -> dict[str, Any]:
		try:
			data = self._get(f"/budgets/{budget_id}")
		except YNABError:
			self._invalidate_budget(budget_id)
			raise
		return data.get("budget", {})

	def get_accounts(self, budget_id: str) -> list[dict[str, Any]]:
		key = ("accounts", budget_id)
		cached = self._cache_get(key)
		if cached is not None:
			return cached
		try:
			data = self._get(f"/budgets/{budget_id}/accounts")
		except YNABError:
			self._invalidate_budget(budget_id)
			raise
		accounts = list(data.get("accounts", []))
		self._cache_put(key, accounts)
		return accounts

	def get_categories(self, budget_id: str) -> list[dict[str, Any]]:
		key = ("categories", budget_id)
		cached = self._cache_get(key)
		if cached is not None:
			return cached
		try:
			data = self._get(f"/budgets/{budget_id}/categories")
		except YNABError:
			self._invalidate_budget(budget_id)
			raise
		groups = list(data.get("category_groups", []))
		self._cache_put(key, groups)
		return groups

	def get_scheduled_transactions(self, budget_id: str) -> list[dict[str, Any]]:
		key = ("scheduled_transactions", budget_id)
		cached = self._cache_get(key)
		if cached is not None:
			return cached
		try:
			data = self._get(f"/budgets/{budget_id}/scheduled_transactions")
		except YNABError:
			self._invalidate_budget(budget_id)
			raise
		txns = list(data.get("scheduled_transactions", []))
		self._cache_put(key, txns)
		return txns

	def get_transactions_since(self, budget_id: str, since_date: str) -> list[dict[str, Any]]:
		"""Fetch all budget transactions on or after since_date. Supports
		superset-reuse: if an earlier-since cached entry exists within TTL,
		filter it client-side instead of refetching."""
		# Try exact match first
		exact_key = ("transactions", budget_id, since_date)
		cached = self._cache_get(exact_key)
		if cached is not None:
			return cached
		# Try superset reuse: a wider cached fetch (earlier since_date) can serve
		# a narrower query via client-side filter. The filtered entry inherits
		# the wider entry's fetched_at so TTL semantics are preserved.
		for key in list(self._cache.keys()):
			if len(key) == 3 and key[0] == "transactions" and key[1] == budget_id and key[2] <= since_date:
				entry = self._cache.get(key)
				if entry is None:
					continue
				wider, fetched_at = entry
				if time.monotonic() - fetched_at >= self._cache_ttl:
					# Expired — skip (don't delete here; let the next _cache_get clean it up)
					continue
				filtered = [t for t in wider if t.get("date", "") >= since_date]
				self._cache_put_at(exact_key, filtered, fetched_at)
				return filtered
		# Miss — fetch
		try:
			data = self._get(f"/budgets/{budget_id}/transactions", params={"since_date": since_date})
		except YNABError:
			self._invalidate_budget(budget_id)
			raise
		txns = list(data.get("transactions", []))
		self._cache_put(exact_key, txns)
		return txns

	def get_account_transactions(self, budget_id: str, account_id: str, since_date: str) -> list[dict[str, Any]]:
		key = ("account_transactions", budget_id, account_id, since_date)
		cached = self._cache_get(key)
		if cached is not None:
			return cached
		try:
			data = self._get(
				f"/budgets/{budget_id}/accounts/{account_id}/transactions",
				params={"since_date": since_date},
			)
		except YNABError:
			self._invalidate_budget(budget_id)
			raise
		txns = list(data.get("transactions", []))
		self._cache_put(key, txns)
		return txns

	def get_category_transactions(self, budget_id: str, category_id: str, since_date: str) -> list[dict[str, Any]]:
		key = ("category_transactions", budget_id, category_id, since_date)
		cached = self._cache_get(key)
		if cached is not None:
			return cached
		try:
			data = self._get(
				f"/budgets/{budget_id}/categories/{category_id}/transactions",
				params={"since_date": since_date},
			)
		except YNABError:
			self._invalidate_budget(budget_id)
			raise
		txns = list(data.get("transactions", []))
		self._cache_put(key, txns)
		return txns

	def get_month(self, budget_id: str, month: str) -> dict[str, Any]:
		# /months/{month} is not cached (small payload, infrequent access).
		try:
			data = self._get(f"/budgets/{budget_id}/months/{month}")
		except YNABError:
			self._invalidate_budget(budget_id)
			raise
		return data.get("month", {})
