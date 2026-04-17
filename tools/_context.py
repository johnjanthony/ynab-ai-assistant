"""Per-request execution context threaded into every tool function.

Constructed once by server.py and passed positionally. Keeps tool
signatures free of boilerplate and keeps the MCP-exposed argument
lists clean."""

from __future__ import annotations

from dataclasses import dataclass

from config import Config
from ynab_client import YNABClient


@dataclass(frozen=True)
class ToolContext:
	client: YNABClient
	cfg: Config
