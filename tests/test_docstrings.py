"""Docstring/schema consistency checks for LLM-facing tool descriptions.

For each registered MCP tool, verifies that every parameter in the
JSON schema is named in the description (so the LLM sees full arg
documentation) and that the description doesn't reference parameters
that don't exist in the schema (avoids rot after renames)."""

import re

import pytest
from fastmcp import Client

import server


@pytest.mark.asyncio
async def test_every_schema_param_appears_in_docstring():
    """Every parameter defined in a tool's JSON schema must be mentioned in its description so the LLM has documentation for every argument it can pass."""
    async with Client(server.mcp) as client:
        tools = await client.list_tools()
        failures = []
        for tool in tools:
            props = (tool.inputSchema or {}).get("properties", {})
            desc = tool.description or ""
            for param_name in props:
                # Accept either `param_name` (backticked), or plain word occurrence
                if not re.search(rf"\b{re.escape(param_name)}\b", desc):
                    failures.append(f"{tool.name}: schema param '{param_name}' not mentioned in description")
        assert not failures, "\n".join(failures)


@pytest.mark.asyncio
async def test_no_stale_param_mentions_in_docstring():
    """Backtick-quoted snake_case tokens in a tool description must correspond to actual schema parameters — stale references left over after renames are caught before they mislead the LLM."""
    async with Client(server.mcp) as client:
        tools = await client.list_tools()
        failures = []
        for tool in tools:
            props = set((tool.inputSchema or {}).get("properties", {}).keys())
            desc = tool.description or ""
            # Look for snake_case tokens in backticks
            backticked = set(re.findall(r"`([a-z_][a-z0-9_]*)`", desc))
            # Filter: we only care about tokens that look like tool params (have underscores
            # or match common param shapes). Skip tokens that are clearly general identifiers.
            likely_params = {t for t in backticked if "_" in t or t in props}
            # Exclude standard terms that aren't meant to be params
            exclude = {"true", "false", "none", "null"}
            stale = {t for t in likely_params if t not in props and t not in exclude}
            # Also allow the word "budget_id" everywhere — standard optional on every tool
            stale.discard("budget_id")
            # Tools often reference sibling tools or response fields in backticks; whitelist them
            response_field_allowlist = {
                "amount_milliunits", "currency_format", "date_next", "transfer_account_id",
                "category_name", "payee_name", "account_id", "category_id", "is_subtransaction",
                "server_knowledge", "balance_milliunits", "min_balance_milliunits",
                "starting_balance_milliunits", "ending_balance_milliunits",
                "inflow_total", "inflow_total_milliunits", "grand_total", "grand_total_milliunits",
                "total_milliunits", "below_zero_first_date", "days_ahead",
                "refresh_budget_cache", "search_transactions", "spending_summary",
                "list_budgets", "list_accounts", "list_categories", "find_last_transactions",
                "get_month_budget", "list_scheduled_transactions", "project_account_balance",
                "export_transactions",
            }
            stale -= response_field_allowlist
            if stale:
                failures.append(f"{tool.name}: description mentions unknown params {sorted(stale)}")
        assert not failures, "\n".join(failures)
