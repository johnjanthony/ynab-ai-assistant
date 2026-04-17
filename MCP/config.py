"""Server configuration loaded from environment variables.

Fails fast at startup if YNAB_PERSONAL_TOKEN is missing. Validates the
HTTP-transport config when transport=http.
"""

from __future__ import annotations

import os
from dataclasses import dataclass


class MissingTokenError(RuntimeError):
	"""Raised at server startup when YNAB_PERSONAL_TOKEN is not set."""


@dataclass(frozen=True)
class Config:
	token: str
	default_budget_id: str | None
	request_timeout: float
	cache_ttl: int
	export_dir: str
	transport: str
	http_host: str
	http_port: int
	http_api_key: str | None

	@classmethod
	def from_env(cls) -> "Config":
		token = os.environ.get("YNAB_PERSONAL_TOKEN")
		if not token:
			raise MissingTokenError(
				"YNAB_PERSONAL_TOKEN is not set. Create a Personal Access Token at "
				"https://app.ynab.com/settings/developer and export it before starting the server."
			)

		transport = os.environ.get("YNAB_MCP_TRANSPORT", "stdio").lower()
		if transport not in ("stdio", "http"):
			raise ValueError(f"YNAB_MCP_TRANSPORT must be 'stdio' or 'http', got: {transport!r}")

		http_api_key = os.environ.get("YNAB_MCP_API_KEY")
		if transport == "http" and not http_api_key:
			raise ValueError(
				"YNAB_MCP_TRANSPORT=http requires YNAB_MCP_API_KEY to be set "
				"(bearer token clients must present in Authorization header)."
			)

		return cls(
			token=token,
			default_budget_id=os.environ.get("YNAB_DEFAULT_BUDGET_ID") or None,
			request_timeout=float(os.environ.get("YNAB_REQUEST_TIMEOUT", "30.0")),
			cache_ttl=int(os.environ.get("YNAB_CACHE_TTL", "300")),
			export_dir=os.environ.get("YNAB_EXPORT_DIR", "./exports"),
			transport=transport,
			http_host=os.environ.get("YNAB_MCP_HOST", "127.0.0.1"),
			http_port=int(os.environ.get("YNAB_MCP_PORT", "8765")),
			http_api_key=http_api_key,
		)


def resolve_budget_id(arg: str | None, cfg: Config) -> str | None:
	"""Return the caller's `budget_id` arg if set, else the server-configured
	default. Returns None when neither is available — tools translate that
	into a BadInput error."""
	if arg:
		return arg
	return cfg.default_budget_id
