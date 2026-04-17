# YNAB MCP Server

A personal, read-only Model Context Protocol (MCP) server that exposes your YNAB budget to AI agents for spending forensics and cash-flow forecasting.

## What it does

Eleven read-only tools over the YNAB v1 API:

- **Discovery:** `list_budgets`, `list_accounts`, `list_categories`
- **Forensics:** `find_last_transactions`, `search_transactions`, `spending_summary`, `get_month_budget`
- **Forecasting:** `list_scheduled_transactions`, `project_account_balance`
- **Bulk export:** `export_transactions` (CSV/JSON on disk for charting)
- **Cache control:** `refresh_budget_cache`

See `docs/superpowers/specs/2026-04-16-ynab-mcp-forensics-design.md` for the full design.

## Setup

1. Create a YNAB Personal Access Token at <https://app.ynab.com/settings/developer>.
2. Clone this repo, then:

   ```bash
   python -m pip install -e .
   cp .env.example .env
   # Edit .env: set YNAB_PERSONAL_TOKEN
   # Optionally set YNAB_DEFAULT_BUDGET_ID=last-used
   ```

3. Verify with the smoke test:

   ```bash
   python tests/smoke_test.py
   ```

   You should see output for each of the 11 tools.

## Client configuration

### Claude Code

Add to `.mcp.json` in your workspace:

```json
{
  "mcpServers": {
    "ynab": {
      "command": "python",
      "args": ["c:/Work/YNAB_mcp/server.py"],
      "env": {
        "YNAB_PERSONAL_TOKEN": "your-pat-here",
        "YNAB_DEFAULT_BUDGET_ID": "last-used"
      }
    }
  }
}
```

### Claude Desktop

Edit `%APPDATA%\Claude\claude_desktop_config.json` (Windows) or `~/Library/Application Support/Claude/claude_desktop_config.json` (macOS):

```json
{
  "mcpServers": {
    "ynab": {
      "command": "python",
      "args": ["c:/Work/YNAB_mcp/server.py"],
      "env": {
        "YNAB_PERSONAL_TOKEN": "your-pat-here",
        "YNAB_DEFAULT_BUDGET_ID": "last-used"
      }
    }
  }
}
```

Restart Claude Desktop.

### Gemini CLI

Edit `~/.gemini/settings.json`:

```json
{
  "mcpServers": {
    "ynab": {
      "command": "python",
      "args": ["c:/Work/YNAB_mcp/server.py"],
      "env": {
        "YNAB_PERSONAL_TOKEN": "your-pat-here",
        "YNAB_DEFAULT_BUDGET_ID": "last-used"
      }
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

- **`twiceAMonth` semantics are community-observed, not officially documented.** YNAB's public API doesn't specify how this frequency expands. The server assumes a monthly anchor pair (anchor date + 15 days), with the per-month anchor reset to the same day-of-month via `relativedelta(months=+1)` — so a semi-monthly transaction on the 31st yields `Jan 31, Feb 15, Feb 28, Mar 15, Mar 31` etc. (no drift). If your budget has such a scheduled transaction, verify the smoke test's `twiceAMonth verification` output matches what YNAB's UI shows.

- **Pending card transactions aren't visible.** YNAB's API excludes charges that are pending at the bank but haven't posted yet. A card swipe made today may not appear for 1-2 days. `project_account_balance` starts from YNAB's known balance, which also excludes pending-but-unposted charges; forecasts self-correct once charges post.

- **`spending_summary` with `filter_category` drops split transactions.** Parent transactions with `category_name == "Split"` are filtered out at the scope step, even when a subtransaction matches the filter. For split-scoped category analysis, use `search_transactions` or `export_transactions` with `expand_splits=True` instead. Non-split transactions filter correctly.

- **No live progress updates on long operations.** `find_last_transactions` (widening to 3 years when no 365d hit), `spending_summary` (aggregating thousands of transactions), and `project_account_balance` (projecting many accounts through a far-future date) can take several seconds on large budgets without feedback. Could be added via FastMCP's `ctx.info()` in a follow-up.

- **Per-process TTL cache only.** Cache is in-memory, wiped on server restart. First call after restart pays the full fetch cost (typically a few MB for `/transactions`). Acceptable for a short-lived stdio server; noticeable for long-lived HTTP mode.

- **YNAB rate limit: 200 requests/hour per PAT.** Not reachable in normal conversation use because the TTL cache amortizes repeat queries, but heavy scripting could trip it. The client retries on 429 with exponential backoff; if retries exhaust, tools return a `RateLimit` error.

- **No Gemini web UI support.** Google's consumer web product does not expose an MCP client surface (as of 2026-04-16). Use Gemini CLI, Claude Code, or Claude Desktop instead.

## License

Personal use. Not published.
