# YNAB MCP Server

> **🗄️ ARCHIVED — This Python server is no longer the current implementation.**
>
> The production server is the Java Spring Boot implementation in [`HTTP-Server/`](../HTTP-Server/), which exposes the same 11 tools over both MCP-SSE (for Claude Code / MCP clients) and REST (for the Chrome extension) via a single always-on Windows Service. The Java test suite is the authoritative behavioural spec — see the monorepo [README](../README.md) for setup and [docs/testing-gaps.md](../docs/testing-gaps.md) for coverage notes.
>
> The code and docs below are preserved for archaeological reference: the Python test suite was the specification the Java port was validated against, and the workflow/client-config examples remain useful as historical context. **Do not follow the install instructions below for a new setup** — they register a server that has been superseded.

A personal, read-only Model Context Protocol (MCP) server that exposes your YNAB budget to AI agents for spending forensics and cash-flow forecasting.

## What it does

Eleven read-only tools over the YNAB v1 API:

- **Discovery:** `list_budgets`, `list_accounts`, `list_categories`
- **Forensics:** `find_last_transactions`, `search_transactions`, `spending_summary`, `get_month_budget`
- **Forecasting:** `list_scheduled_transactions`, `project_account_balance`
- **Bulk export:** `export_transactions` (CSV/JSON on disk for charting)
- **Cache control:** `refresh_budget_cache`

## Project documentation

- **Full design spec:** `docs/superpowers/specs/2026-04-16-ynab-mcp-forensics-design.md`
- **Implementation plan (executed):** `docs/superpowers/plans/2026-04-16-ynab-mcp-forensics.md`
- **Design decisions & gotchas:** `docs/decisions.md`
- **Smoke-testing walkthrough:** `docs/smoke-testing.md`

## Setup

1. Install the package:

   ```powershell
   python -m pip install -e .
   ```

2. Create a YNAB Personal Access Token at <https://app.ynab.com/settings/developer>.

3. Set the token at Windows user level (run once — inherits into every shell and every MCP client):

   ```powershell
   [Environment]::SetEnvironmentVariable("YNAB_PERSONAL_TOKEN", "your_pat_here", "User")
   [Environment]::SetEnvironmentVariable("YNAB_DEFAULT_BUDGET_ID", "last-used", "User")
   ```

   Session-only, `.env` + `python-dotenv`, and Git Bash alternatives are documented in [`docs/smoke-testing.md`](docs/smoke-testing.md) Phase 0.2.

4. Verify in a new PowerShell window:

   ```powershell
   python tests/smoke_test.py
   ```

   You should see output for each of the 11 tools ending with `✅ Smoke test complete.`

## Client configuration

For every client below, when you've already set the env vars at the Windows user level (Setup step 3), the client inherits them automatically — no `"env"` block needed in the client's config file. The examples below omit the `"env"` block for that reason. If you're using session-only env vars or `.env`, add an explicit `"env"` block with `YNAB_PERSONAL_TOKEN` and `YNAB_DEFAULT_BUDGET_ID`.

### Claude Code

Register the server once at user scope (available in every workspace, not just `YNAB_mcp/`):

```powershell
claude mcp add ynab --scope user -- python c:/Work/YNAB/MCP/server.py
```

Verify:

```powershell
claude mcp list
```

Expected: `ynab: python c:/Work/YNAB/MCP/server.py - ✓ Connected` with scope `user`.

The `--` separator prevents the `c:/...` path from being parsed as a flag. If you need to remove and re-register later: `claude mcp remove ynab --scope user`.

### Claude Desktop

Edit `%APPDATA%\Claude\claude_desktop_config.json` (Windows) or `~/Library/Application Support/Claude/claude_desktop_config.json` (macOS):

```json
{
  "mcpServers": {
    "ynab": {
      "command": "python",
      "args": ["c:/Work/YNAB/MCP/server.py"]
    }
  }
}
```

Restart Claude Desktop.

### Other stdio MCP clients

For any MCP client that launches a stdio subprocess, register the server in that client's MCP config (the shape mirrors the examples above):

```json
{
  "mcpServers": {
    "ynab": {
      "command": "python",
      "args": ["c:/Work/YNAB/MCP/server.py"]
    }
  }
}
```

### Claude.ai (web, remote integration)

Requires running the server in HTTP mode and exposing it publicly (e.g., via a Cloudflare Tunnel or ngrok):

```bash
YNAB_MCP_TRANSPORT=http YNAB_MCP_API_KEY=$(openssl rand -hex 32) python server.py
```

Then configure Claude.ai to connect to the resulting URL with the API key as a bearer token.

### Gemini web

Not supported. Google's consumer web product does not expose an MCP client surface.

## Skill manifest

`SKILL.md` provides the persona and behavioral rules that travel with the server. Some MCP clients auto-load skills from `SKILL.md` in the server directory; for those that don't, paste the contents into your agent's system prompt or CLAUDE.md / GEMINI.md / AGENTS.md.

## Example questions

- "When did I last eat at Chipotle?"
- "How much did I spend on groceries each of the last 3 months?"
- "Any accounts at risk of going below zero in the next 30 days?"
- "Export last year's transactions so we can chart category trends."

## Charting workflow (Claude Code)

When you ask for a chart, the agent will call `export_transactions` to write a CSV under `exports/`, then write a Python script that reads it with pandas and generates an interactive Plotly HTML file. Dependencies (one-time):

```bash
pip install pandas plotly
```

## Running

- **Stdio (default — for local MCP clients):**

  ```bash
  python server.py
  ```

- **HTTP (for web clients):**

  ```bash
  YNAB_MCP_TRANSPORT=http YNAB_MCP_API_KEY=<strong-random-string> python server.py
  ```

## Development

- Unit tests: `python -m pytest`
- Smoke test (hits real YNAB): `python tests/smoke_test.py`
- All logic in pure Python with standard testing — no HTTP mocking library.

## Known limitations

Deliberate scope cuts and undocumented YNAB behavior that affects output in specific cases. None are blockers; each has a workaround or acceptable default.

- **USD-only formatting.** All currency values render with a `$` prefix regardless of the budget's currency. Non-USD budgets will show correct numeric amounts with a misleading symbol. The `currency_iso_code` is surfaced in `list_budgets` output for reference.

- **`twiceAMonth` semantics are community-observed, not officially documented.** YNAB's public API doesn't specify how this frequency expands. The server assumes a monthly anchor pair (anchor date + 15 days), with each month's anchor computed from the ORIGINAL `date_next` via `start + relativedelta(months=i)` (not chained from the previous month's result) so a semi-monthly transaction on the 31st yields `Jan 31, Feb 15, Feb 28, Mar 15, Mar 31` etc. — no cumulative drift after Feb's clamp. If your budget has such a scheduled transaction, verify the smoke test's `twiceAMonth verification` output matches what YNAB's UI shows.

- **Pending card transactions aren't visible.** YNAB's API excludes charges that are pending at the bank but haven't posted yet. A card swipe made today may not appear for 1-2 days. `project_account_balance` starts from YNAB's known balance, which also excludes pending-but-unposted charges; forecasts self-correct once charges post.

- **No live progress updates on long operations.** `find_last_transactions` (widening to 3 years when no 365d hit), `spending_summary` (aggregating thousands of transactions), and `project_account_balance` (projecting many accounts through a far-future date) can take several seconds on large budgets without feedback. Could be added via FastMCP's `ctx.info()` in a follow-up.

- **Per-process TTL cache only.** Cache is in-memory, wiped on server restart. First call after restart pays the full fetch cost (typically a few MB for `/transactions`). Acceptable for a short-lived stdio server; noticeable for long-lived HTTP mode.

- **YNAB rate limit: 200 requests/hour per PAT.** Not reachable in normal conversation use because the TTL cache amortizes repeat queries, but heavy scripting could trip it. The client retries on 429 with exponential backoff; if retries exhaust, tools return a `RateLimit` error.

- **No Gemini web UI support.** Google's consumer web product does not expose an MCP client surface (as of 2026-04-17). Use Claude Code or Claude Desktop instead.

- **Income detection is by exact category name.** `spending_summary` routes income to `inflow_total` by matching categories named exactly `Inflow: Ready to Assign` or `Inflow: For Next Month` (YNAB's default income category names, regardless of which group they live under). If you've renamed those categories, or if you use additional custom income categories, income will instead show up in the month/category rows as negative outflow (refund-equivalent). Fix by editing `_INCOME_CATEGORY_NAMES` in `tools/forensics.py` to include your actual category names.

- **Credit-card / debt accounts are never flagged `below_zero` by `project_account_balance`.** Credit cards, lines of credit, and loan accounts (mortgage, auto, student, medical, personal, other) have naturally negative balances — that's "you owe this much," not "you've overdrawn." Only asset accounts (checking, savings, cash, investment) can trigger `below_zero: true`. `min_balance` / `min_balance_milliunits` still report the actual projected low for every account so the raw data is available; only the risk flag is suppressed for debt types.

## License

Personal use. Not published.
