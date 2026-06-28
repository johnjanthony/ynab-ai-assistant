# YNAB MCP Server — Design Spec

**Date:** 2026-04-16
**Status:** Draft for review
**Author:** John Anthony (with Claude)

## 1. Purpose

Expose a personal YNAB budget to AI agents over MCP, purpose-built for **spending forensics** and **cash-flow forecasting**. Read-only. Private, local server.

Representative queries the server must answer well:

- "When did I last eat at Chipotle?"
- "When did we last get cat food?"
- "What did we spend on Dec 15?"
- "How much did I spend on groceries in each of the last 3 months?"
- "What are my top 10 payees last quarter?"
- "How did last March go vs budget?"
- "What scheduled transactions are coming up in the next 30 days?"
- "Are any of my accounts in danger of running out of funds next month?"

## 2. Scope

**In scope:** read-only queries against budget metadata, accounts, categories, transactions (current and historical), month views, scheduled transactions, and balance projection.

**Out of scope:** writes of any kind (no create/update transaction, no move money, no approve imports), OAuth flow (PAT only), webhooks.

**Out of scope but may re-enter later:** write tools behind an explicit `YNAB_ENABLE_WRITES=1` gate. Not designed for in this spec.

## 3. Stack

- Python 3.10+
- `fastmcp` for MCP server framework (supports both `stdio` and HTTP/SSE transports via launch flag — see §12)
- `requests` (sync) for HTTP
- `python-dateutil` for `relativedelta` (safe month arithmetic in scheduled-transaction expansion — §6.3)
- Standard library for everything else
- Test deps: `pytest`

## 4. Architecture

```text
YNAB_mcp/
├── server.py              # FastMCP server, tool registrations, transport dispatch
├── ynab_client.py         # HTTP client: auth, transport, TTL cache, retries/backoff, error translation
├── tools.py               # Tool functions: validate, call client, filter/aggregate, format
├── formatting.py          # Hardcoded-USD currency formatter + date/month parsers
├── config.py              # Env resolution, default budget fallback, startup validation
├── SKILL.md               # Portable skill manifest (persona + rules)
├── requirements.txt
├── .env.example
└── tests/
    ├── test_tools.py
    ├── test_formatting.py
    └── test_docstrings.py # Schema-vs-docstring consistency
```

### 4.1 Module responsibilities

**`ynab_client.YNABClient`** — one instance per server process. Owns:

- A persistent `requests.Session` with the `Authorization: Bearer <PAT>` header.
- Raw endpoint wrappers: `get_budgets`, `get_budget`, `get_accounts`, `get_categories`, `get_month`, `get_transactions_since`, `get_account_transactions`, `get_category_transactions`, `get_scheduled_transactions`.
- TTL cache: a dict keyed by `(budget_id, entity_type)` storing the most recent payload and its `fetched_at`. On lookup: return cached if fresh, otherwise refetch full payload.
- Retry/backoff on 429 and 5xx (exponential: 1s, 2s, 4s, max 3 tries; honor `Retry-After` header if present).
- Error translation: converts HTTP errors + YNAB error body into typed exceptions.

**`tools.py`** — one function per registered MCP tool (11 tools, §5). Each tool:

- Validates inputs (date formats, enum values, limit bounds). Returns structured error on bad input instead of raising.
- Resolves `budget_id` via default-budget fallback.
- Calls `YNABClient` methods.
- Applies any client-side filters/aggregations.
- Formats currency via `formatting.py` (hardcoded USD, per §6.2).
- Returns a compact dict/list. Never raises.
- Emits `ctx.info(...)` progress messages on calls that fetch bulk data (full-budget transaction pulls).

**`formatting.py`** — stateless formatters:

- `format_currency(milliunits: int | None) -> str` — returns USD-style string: `$12.50`, `-$4.20`, `$1,234.56`. None → `$0.00`. Hardcoded USD; this is a personal tool.
- `parse_month(value) -> str` — accepts `"2026-03"`, `"2026-03-01"`, or `"current"`; returns the exact form YNAB expects (`YYYY-MM-01` or `"current"`).
- `parse_date(value) -> str` — validates `YYYY-MM-DD`, raises `BadInput` on anything else.

**`config.py`** — reads env at startup; raises a clear `MissingTokenError` immediately if `YNAB_PERSONAL_TOKEN` is unset. Provides `resolve_budget_id(arg: str | None) -> str` that applies the default-budget fallback.

**`server.py`** — imports tools, wires them into FastMCP with proper type hints and docstrings, and dispatches to the stdio or HTTP transport based on `YNAB_MCP_TRANSPORT` (§12). No business logic.

## 5. Tool Surface

All 11 tools take an optional `budget_id`; if omitted, fall back to `YNAB_DEFAULT_BUDGET_ID`; if that's also unset, return `{"error": {"type": "BadInput", ...}}` indicating the missing budget.

### 5.1 `list_budgets()`

- **Endpoint:** `GET /v1/budgets`
- **Args:** none
- **Returns:**

    ```text
    [{"id": str, "name": str, "last_modified_on": str, "currency_iso_code": str | None}, ...]
    ```

- **Notes:** Does not accept `last_knowledge_of_server`. Always a full fetch.

### 5.2 `list_accounts(budget_id=None, include_closed=False)`

- **Endpoint:** `GET /v1/budgets/{budget_id}/accounts` (cached per §6.4).
- **Returns:**

    ```text
    [{"id": str, "name": str, "type": str, "on_budget": bool, "closed": bool,
      "balance": str,           # formatted
      "cleared_balance": str,
      "uncleared_balance": str}, ...]
    ```

- **Filters:** `closed=true` and `deleted=true` entries filtered out unless `include_closed=True`.

### 5.3 `list_categories(budget_id=None)`

- **Endpoint:** `GET /v1/budgets/{budget_id}/categories` (current-month view, cached per §6.4).
- **Returns:**

    ```text
    {"groups": [
      {"group_name": str, "categories": [
        {"id": str, "name": str, "budgeted": str, "activity": str, "balance": str,
         "balance_milliunits": int,   # for sorting / threshold checks by caller
         "overdrawn": bool}]}]}
    ```

- **Filters:** Skips `deleted` and `hidden` categories and groups. Skips the `Credit Card Payments` and `Internal Master Category` system groups.
- **Flag:** `overdrawn = balance < 0`. Informational signal for the model; no mandatory formatting.

### 5.4 `find_last_transactions(query, budget_id=None, limit=5)`

- **Endpoint:** `GET /v1/budgets/{budget_id}/transactions?since_date=<today - 365d>`
- **Args:** `query: str` (required), `budget_id: str | None`, `limit: int` (1-50, default 5).
- **Behavior:** Case-insensitive substring match against `payee_name`, `memo`, and `category_name` (any-match). Sort by `date` desc, then `amount` desc (larger magnitude wins for ties). Return top `limit`.
- **Returns:**

    ```text
    [{"date": "YYYY-MM-DD", "payee_name": str | None, "memo": str | None,
      "category_name": str | None, "account_name": str,
      "amount": str, "cleared": bool, "approved": bool}, ...]
    ```

- **Fallback:** If zero matches in the last 365 days, widen to 3 years and retry once, with a `ctx.info("widening lookback to 3 years")` log. If still zero, return empty list.

### 5.5 `spending_summary(start_date, end_date, group_by='category', budget_id=None, filter_category=None, filter_payee=None, filter_month=None)`

- **Endpoint:** `GET /v1/budgets/{budget_id}/transactions?since_date={start_date}`
- **Args:**
  - `start_date`, `end_date` — ISO `YYYY-MM-DD`. Required unless `filter_month` is given.
  - `group_by` — one of `'category'`, `'payee'`, `'month'`. Default `'category'`.
  - `filter_category`, `filter_payee` — optional substring matches (case-insensitive). Scope the aggregation.
  - `filter_month` — optional `"YYYY-MM"`. Convenience: if set, overrides `start_date`/`end_date` to that month's bounds.
- **Behavior:**
  - Pull transactions `since start_date`, filter to `date <= end_date` client-side.
  - Apply `filter_category` / `filter_payee` substring matches.
  - For `group_by='category'` or `'payee'`: **use subtransaction amounts for splits** (parent `category_name == "Split"` is skipped, children count). Aggregate by group key, sort desc by total outflow.
  - For `group_by='month'`: use parent transaction amounts (splits collapse). Aggregate by `YYYY-MM`, sort chronologically.
  - Apply **net-by-category / income-excluded semantics** (see below) when placing each transaction into either a group row or `inflow_total`.
  - **Integer aggregation:** all sums are computed on the integer milliunit values (per §6.2). `total_milliunits` and `grand_total_milliunits` are the authoritative values; the formatted `total` and `grand_total` strings are derived from them once, after aggregation completes.
- **Returns:**

    ```text
    {"group_by": "category" | "payee" | "month",
     "start_date": "YYYY-MM-DD", "end_date": "YYYY-MM-DD",
     "rows": [{"key": str, "total": str, "total_milliunits": int, "count": int}, ...],
     "grand_total": str, "grand_total_milliunits": int,
     "inflow_total": str, "inflow_total_milliunits": int}
    ```

- **Sign / net / income semantics:**
  - Each non-excluded transaction contributes its signed milliunit `amount` to its group's `total_milliunits` (YNAB convention: outflow negative, inflow positive). After aggregation, the sign is flipped so `total` / `grand_total` display spending as positive numbers. A group whose net is refund-heavy (refunds exceed spending) shows a **negative** `total` — this is intentional, it tells the user they got more back than they spent in that group.
  - **Income transactions are excluded from `rows`** and summed into `inflow_total` / `inflow_total_milliunits` instead. A transaction is considered income when its category belongs to an income-type category group — the special `Inflow: Ready to Assign` group, and any group YNAB marks as income (e.g., pre-v2 `Income v1`/`Income v2` groups). This covers paychecks, interest, gifts, etc.
  - **Refunds within expense categories stay with their category row.** A positive-amount transaction categorized to an expense category (e.g., a $50 Amazon refund to "Household Goods") reduces that category's net outflow. This is the net-by-category rule: "how much did I actually spend, net of refunds?" is what the row total answers.
  - **Transfers** (transactions with `transfer_account_id` set) are excluded from both `rows` and `inflow_total` — they're internal money moves, not spending or income.
  - **Uncategorized transactions** (happen with unapproved imports that lack a category): for `group_by='category'`, they collapse into a synthetic row with `key = "(Uncategorized)"`. For `group_by='payee'` or `'month'`, they're grouped by their payee/month as usual.
  - For `group_by='month'`, each month's `total` is the net expense outflow for the month (income and transfers excluded; refunds net against spending across the month).

### 5.6 `get_month_budget(month, budget_id=None)`

- **Endpoint:** `GET /v1/budgets/{budget_id}/months/{YYYY-MM-01}` (also accepts `"current"`).
- **Args:** `month` — accepts `"YYYY-MM"`, `"YYYY-MM-01"`, or `"current"`.
- **Returns:**

    ```text
    {"month": "YYYY-MM-01",
     "income": str, "budgeted": str, "activity": str, "to_be_budgeted": str,
     "age_of_money": int | None,
     "categories": [{"name": str, "group": str,
                     "budgeted": str, "activity": str, "balance": str,
                     "overdrawn": bool}, ...]}
    ```

- **Errors:** 404 → `{"error": {"type": "NotFound", "message": "Month YYYY-MM not found"}}`.

### 5.7 `search_transactions(budget_id=None, query=None, start_date=None, end_date=None, account=None, category=None, min_amount=None, max_amount=None, limit=50)`

- **Endpoint:** routes by most selective structured filter:
  - `account` given → `GET /v1/budgets/{id}/accounts/{account_id}/transactions`
  - `category` given (and no account) → `GET /v1/budgets/{id}/categories/{category_id}/transactions`
  - neither → `GET /v1/budgets/{id}/transactions`
- **All three endpoints accept `since_date` only**; `end_date`, `query`, `min/max_amount` filtered client-side.
- **Args:**
  - `account`, `category` — accept **UUID or name substring**. Resolved via cached `list_accounts` / `list_categories` (substring, case-insensitive, must match exactly one). On ambiguity, return `BadInput` with the matching names so the model can disambiguate.
  - `min_amount`, `max_amount` — in whole currency units (e.g., `50` = $50.00). Converted to milliunits internally. Compared against `abs(amount_milliunits)` so users can say "transactions over $100" without worrying about sign.
  - `limit` — 1-200, default 50.
- **Returns:** same transaction shape as §5.4, capped at `limit`.

### 5.8 `list_scheduled_transactions(budget_id=None, days_ahead=30)`

- **Endpoint:** `GET /v1/budgets/{budget_id}/scheduled_transactions` (cached per §6.4).
- **Behavior:** For each non-deleted scheduled transaction, expand future occurrences from `date_next` using `frequency` (see §6.3) up to `today + days_ahead`. Sort by occurrence date asc.
- **Args:** `days_ahead` — 1-365, default 30.
- **Returns:**

    ```text
    [{"occurs_on": "YYYY-MM-DD", "payee_name": str | None, "category_name": str | None,
      "account_name": str, "amount": str, "amount_milliunits": int,
      "frequency": str, "memo": str | None}, ...]
    ```

### 5.9 `project_account_balance(through_date, budget_id=None, account=None)`

- **Endpoints:** `GET /v1/budgets/{id}/accounts` + `GET /v1/budgets/{id}/scheduled_transactions`.
- **Args:** `account` — optional UUID or name substring. If omitted, project all **on-budget, non-closed, non-deleted** accounts.
- **Behavior:**
  - Determine the set of accounts to project (single account resolved from `account`, or all on-budget, non-closed, non-deleted accounts).
  - Start from each projected account's current `balance` (milliunits).
  - Expand scheduled transactions per §6.3 through `through_date`. **Only consider scheduled transactions where `account_id` or `transfer_account_id` matches one of the projected accounts** — others have no effect on these balances.
  - Apply each occurrence: debit/credit to `account_id`; for transfers (non-null `transfer_account_id`), also apply the opposite-signed amount to the transfer target if that target is also in the projected set.
  - Track `min_balance` (and its date) across the window.
  - **Integer arithmetic:** all balance math — running balances, min/max tracking, transfer application — is in integer milliunits (per §6.2). Formatted currency strings are derived once at the end, per returned field.
- **Returns:**

    ```text
    [{"account_id": str, "account_name": str,
      "starting_balance": str, "starting_balance_milliunits": int,
      "ending_balance": str, "ending_balance_milliunits": int,
      "min_balance": str, "min_balance_milliunits": int,
      "min_balance_date": "YYYY-MM-DD",
      "below_zero": bool, "below_zero_first_date": "YYYY-MM-DD" | None,
      "applied_transaction_count": int}, ...]
    ```

### 5.10 `refresh_budget_cache(budget_id=None)`

Manual knob for the model (or user) to invalidate cached data — typically after the user edits the budget in the YNAB web app, or when a query result looks implausibly stale.

- **Args:** `budget_id: str | None` — standard default-budget fallback.
- **Behavior:** Drops all cache entries keyed `(budget_id, *)`. Makes **no HTTP calls** — the next tool call that needs data will refetch fresh on cache miss.
- **Returns:**

    ```text
    {"budget_id": str,
     "cleared": ["accounts", "categories", "transactions", ...]}
    ```

- **Notes:** Idempotent. Calling it when the cache is already empty returns `cleared: []`.

### 5.11 `export_transactions(start_date, end_date, budget_id=None, account=None, category=None, expand_splits=False, fields=None, format='csv')`

File-based export for charting, trend visualization, and bulk dataset analysis. Writes the result to disk and returns a small metadata dict — transaction data never enters the LLM conversation context.

- **Endpoint:** same path as `search_transactions` — `GET /v1/budgets/{id}/transactions?since_date={start_date}` (or scoped variants if `account`/`category` given). Uses TTL cache (§6.4).
- **Args:**
  - `start_date`, `end_date` — ISO `YYYY-MM-DD`. Required.
  - `account`, `category` — UUID or name substring. Same resolution as §5.7.
  - `expand_splits: bool` — when `True`, subtransactions are unpacked into their own rows (date/payee/account inherited from parent, `is_subtransaction` column added). Default `False` (parent rows only).
  - `fields: list[str] | None` — optional column projection. When set, only the named columns are written. Defaults to all columns (see below).
  - `format: 'csv' | 'json'` — default `'csv'`.
- **Behavior:**
  - Pull transactions in range from the cached client.
  - Apply filters. If `expand_splits`, walk subtransactions.
  - Sanitize the output path (§6.11) and write the file.
  - Cap at 10,000 rows — beyond that, truncate and set `"truncated": true`. Warn via `ctx.info`.
- **Columns (default set):** `date`, `amount` (float), `amount_milliunits` (int), `payee_name`, `category_name`, `account_name`, `memo`, `cleared`, `approved`. Plus `is_subtransaction` when `expand_splits=True`.
- **Returns:**

    ```text
    {"path": "C:/Work/YNAB_mcp/exports/transactions_abc123_2025-04-01_2026-04-16.csv",
     "format": "csv",
     "count": 2847,
     "truncated": false,
     "file_size_bytes": 612384,
     "columns": ["date", "amount", "amount_milliunits", "payee_name",
                 "category_name", "account_name", "memo",
                 "cleared", "approved"],
     "first_row_preview": {"date": "2025-04-03", "amount": -18.42,
                           "amount_milliunits": -18420,
                           "payee_name": "Aldi",
                           "category_name": "Groceries",
                           "account_name": "Checking",
                           "memo": null, "cleared": true, "approved": true}}
    ```

- **Filename policy:** deterministic from query params (budget-id prefix, date range, filter suffix). Same query → same filename → overwrite. Different filters → different filename. See §6.11 for details.
- **Aggregation guidance for downstream code:** use the `amount_milliunits` (int) column for any sums, averages, or running totals — divide by 1000 only at the final display step. Summing the `amount` float column across thousands of rows drifts due to floating-point error. The `amount` float is present for convenience (chart axes, previews); `amount_milliunits` is the authoritative value.

## 6. Cross-cutting Behavior

### 6.1 Configuration (env vars)

| Var | Required | Description |
| --- | --- | --- |
| `YNAB_PERSONAL_TOKEN` | Yes | PAT from <https://app.ynab.com/settings/developer>. Server refuses to start without it. |
| `YNAB_DEFAULT_BUDGET_ID` | No | UUID, or the literal `"last-used"` sentinel. When set, makes `budget_id` parameter optional on all tools. |
| `YNAB_REQUEST_TIMEOUT` | No | Per-request timeout in seconds. Default `30.0`. |
| `YNAB_CACHE_TTL` | No | TTL cache expiry in seconds. Default `300`. |
| `YNAB_EXPORT_DIR` | No | Directory for `export_transactions` output files. Default `./exports/`. Created if missing. |
| `YNAB_MCP_TRANSPORT` | No | `stdio` (default) or `http`. See §12. |
| `YNAB_MCP_HOST` | No | Bind host when `transport=http`. Default `127.0.0.1`. |
| `YNAB_MCP_PORT` | No | Bind port when `transport=http`. Default `8765`. |
| `YNAB_MCP_API_KEY` | No (required when `transport=http`) | Bearer token clients must present on HTTP transport. Server refuses to start in HTTP mode without it. |

### 6.2 Milliunit / currency conversion

- All amounts from YNAB are `int` milliunits. Division by 1000 happens exactly once per value at the tool boundary.
- **Integer-first aggregation rule.** All arithmetic — sums, averages, running balances, scheduled-transaction projection, min/max tracking — is performed on the integer milliunit values, never on floats or formatted strings. Division by 1000 and display formatting happen exactly once, at the final output step. This prevents cumulative floating-point drift on aggregations over thousands of transactions (e.g., `spending_summary` grand totals, `project_account_balance` minimum balances). Applies to all tools that do any math; documented in the per-tool Behavior sections for `spending_summary` (§5.5) and `project_account_balance` (§5.9), and flagged to downstream consumers of `export_transactions` (§5.11).
- Formatting is **hardcoded USD**: `$X.XX` with comma thousands separators, leading `-` for negatives (e.g., `-$1,234.50`). Two decimal places.
- The YNAB `currency_format` object is ignored. If a non-USD budget is ever used with this server, amounts will render with a `$` prefix regardless of the actual currency — acceptable for a single-user personal tool.

### 6.3 Scheduled transaction frequency expansion

YNAB only returns `date_next`. We expand forward using the 13 `frequency` enum values:

| Frequency | Step |
| --- | --- |
| `never` | one-shot (only `date_next` itself) |
| `daily` | +1 day |
| `weekly` | +7 days |
| `everyOtherWeek` | +14 days |
| `twiceAMonth` | Monthly pair: anchor + 0 days, anchor + 15 days. Next month's anchor = same day-of-month (see note — NOT `anchor + 15 days`). |
| `every4Weeks` | +28 days |
| `monthly` | +1 calendar month |
| `everyOtherMonth` | +2 calendar months |
| `every3Months` | +3 calendar months |
| `every4Months` | +4 calendar months |
| `twiceAYear` | +6 calendar months |
| `yearly` | +1 calendar year |
| `everyOtherYear` | +2 calendar years |

**Note on `twiceAMonth`:** The YNAB API docs don't specify exact semantics. Community-observed behavior is a monthly pair with **fixed day-of-month offsets** — if `date_next` is the 5th, occurrences are the 5th and 20th every month, not a rolling 15-day cycle. The naive "every 15 days from `date_next`" drifts over any window crossing a 31-day month (e.g., `May 20 + 15d = June 4`, but YNAB would fire on June 5). Drift compounds, so by day 90 of a forecast the projected dates are noticeably wrong — this is the "ghost money" failure mode: `project_account_balance` says "you have $X on the 30th" when YNAB has actually moved a scheduled bill to the 31st.

**Algorithm:**

```python
from datetime import date, timedelta
from dateutil.relativedelta import relativedelta

def expand_twice_a_month(date_next: date, through_date: date) -> list[date]:
    """Two occurrences per month, 15 days apart, anchored on date_next's day-of-month.
    `relativedelta(months=+1)` rolls to the last valid day when the target day
    doesn't exist (e.g., Jan 31 → Feb 28/29)."""
    occurrences: list[date] = []
    anchor = date_next
    while anchor <= through_date:
        occurrences.append(anchor)
        pair_second = anchor + timedelta(days=15)
        if pair_second <= through_date:
            occurrences.append(pair_second)
        anchor = anchor + relativedelta(months=+1)
    return occurrences
```

**Known limitation:** the per-month anchor reset matches community-observed YNAB behavior but is not publicly documented. The smoke test (§10.2) verifies against a real `twiceAMonth` scheduled transaction in the user's budget. If YNAB's actual logic diverges, this function is the single point of change — forecasting and scheduled-transaction listing both route through it.

### 6.4 TTL cache

YNAB has no pagination and `/transactions` fetches the full history, which can be multi-MB on long-running budgets. To avoid paying that round-trip on every tool call, the client holds a small in-memory cache.

- **Storage:** `{cache_key: (payload, fetched_at)}`.
- **Cache keys.** The key must distinguish endpoints *and* their query parameters so calls with different `since_date` / `account_id` / `category_id` don't collide:
  - `("accounts", budget_id)`
  - `("categories", budget_id)`
  - `("scheduled_transactions", budget_id)`
  - `("transactions", budget_id, since_date)` — full-budget `/transactions?since_date=X`
  - `("account_transactions", budget_id, account_id, since_date)` — `/accounts/{id}/transactions?since_date=X`
  - `("category_transactions", budget_id, category_id, since_date)` — `/categories/{id}/transactions?since_date=X`
- **Superset reuse (optimization).** For the `"transactions"` family, if a cached entry exists with an earlier `since_date` than the current request AND is within TTL, the client returns the cached payload filtered client-side instead of refetching. Avoids duplicating near-identical fetches when successive tool calls widen the date range.
- **Not cached:** `/budgets` list (called rarely), `/months/{month}` (small payload, fetch on demand).
- **Lookup:** if a matching cache entry exists and `now - fetched_at < YNAB_CACHE_TTL`, return it. Otherwise fetch full payload from YNAB and replace the entry.
- **Invalidation:** cache entry dropped on any explicit error from that budget (e.g., 404 after budget deletion).
- **Manual clear:** `refresh_budget_cache(budget_id)` (§5.10) drops all cache entries whose key includes `budget_id`. Returns a list of the broad entity-type families cleared (`"accounts"`, `"categories"`, `"transactions"`, `"scheduled_transactions"`), not the full query-key detail.
- **Process restart wipes the cache.** Acceptable — MCP servers are short-lived.

### 6.5 Rate limiting

YNAB enforces 200 requests/hour/token with no `Retry-After` or `X-Rate-Limit-*` headers. For a single-user local server this limit is not practically reachable. We rely on YNAB's 429 response + retry/backoff (§6.6). If retries are exhausted, return `RateLimit` error.

### 6.6 Retry / backoff

- Retry on HTTP 429, 500, 502, 503, 504. Max 3 attempts total. Exponential delay: 1s, 2s, 4s (plus jitter 0-500ms).
- Honor `Retry-After` header if present (YNAB does not currently send one, but future-proof).
- Do not retry 4xx other than 429.
- Final failure → structured error.

### 6.7 Name-or-id resolution

For `account` and `category` parameters:

1. If value matches UUID shape → use directly.
2. Otherwise, fetch cached `list_accounts` / `list_categories` and substring-match `name` (case-insensitive).
3. If exactly one match → use its id.
4. If zero matches → `BadInput` with message listing a few candidate names.
5. If more than one match → `BadInput` with the matching names so the model can be more specific.

### 6.8 Split transaction handling

Parent transactions with `category_name == "Split"` have a populated `subtransactions[]` array.

- **`find_last_transactions`** returns the parent (with `category_name = "Split"`) and does NOT expand children.
- **`search_transactions`** returns parents only.
- **`spending_summary` with `group_by='category'` or `'payee'`** uses **subtransaction** amounts/categories for attribution (drops parent, uses each child). For `'payee'`, subtransactions inherit the parent's `payee_name`.
- **`spending_summary` with `group_by='month'`** uses parent amounts (subtransactions collapse).

### 6.9 Pending transactions

YNAB's API excludes **bank-pending** transactions from `/transactions` endpoints — charges that have hit the card but haven't been imported into YNAB yet. Already-imported transactions (whether cleared, uncleared, or unapproved) are fully visible.

**Impact on forensics tools** (`find_last_transactions`, `search_transactions`, `spending_summary`): a card charge made today may not appear until it posts and YNAB imports it (typically 1-2 days). SKILL.md Rule 5 makes the model set this expectation for the user.

**Impact on forecasting** (`project_account_balance`): minimal. The starting balance comes from `account.balance` (YNAB's current known state), which already reflects everything imported. Scheduled transactions are user-configured recurring items, unaffected by the pending exclusion. The only edge is a slight starting-balance optimism if bank-pending charges haven't imported yet — self-corrects within 1-2 days and does not distort projections over a 30-day window.

### 6.10 Progress logging

Tools that may fetch large payloads emit `ctx.info(...)` messages:

- `find_last_transactions`: `"Fetching transactions since {since_date}"`.
- `spending_summary`: `"Aggregating N transactions by {group_by}"`.
- `project_account_balance`: `"Projecting N accounts with M scheduled transactions through {through_date}"`.

### 6.11 Export files

`export_transactions` (§5.11) writes result files under `YNAB_EXPORT_DIR`. Rules:

- **Directory resolution:** `YNAB_EXPORT_DIR` if set, else `./exports/` relative to the server's working directory. Created on first write if missing.
- **Path safety:** writes are restricted to the resolved export directory subtree. No user-provided paths, no `..` traversal, no absolute overrides. The tool does not accept a `path` argument.
- **Filename pattern:** `transactions_{budget_short}_{start}_{end}[_{filter_suffix}].{csv|json}` where:
  - `budget_short` = first 8 chars of the budget UUID.
  - `start`, `end` = `YYYY-MM-DD`.
  - `filter_suffix` = sanitized fragment reflecting applied `account`/`category` filters and `expand_splits`. Omitted when no filters. E.g., `_Groceries`, `_Checking_Groceries_splits`.
- **Determinism:** same query produces the same filename — repeat calls overwrite. Different filters produce different filenames.
- **Encoding:** UTF-8 without BOM. CRLF line endings (Windows convention).
- **CSV dialect:** RFC 4180 style — header row, comma separator, `"`-quoted fields only when needed, `"` doubled to escape. Dates as `YYYY-MM-DD` strings. Booleans as `true`/`false` (lowercase). Nulls as empty fields.
- **JSON format:** single top-level array of row objects. Same field types as CSV columns (booleans as JSON `true`/`false`, nulls as `null`, amounts as JSON numbers).
- **Cleanup:** none in v1. Files accumulate; user cleans manually. Add TTL cleanup later if it becomes annoying.
- **Size cap:** 10,000 rows. Beyond that, truncate and set `"truncated": true` in the return; emit `ctx.info` warning.

## 7. Error Taxonomy

All tool errors surface as `{"error": {"type": "...", "message": "...", ...}}`. Tools **never raise**.

| Type | Trigger | Extra fields |
| --- | --- | --- |
| `InvalidToken` | HTTP 401 | `ynab_detail` |
| `NotFound` | Any HTTP 404 (budget, month, account, category) | `resource`, `resource_id` |
| `RateLimit` | HTTP 429 after retries exhausted | — |
| `UpstreamError` | HTTP 5xx, HTTP 403 (subscription/permission issues), network error | `status`, `ynab_detail` |
| `BadInput` | Client-side validation failure: malformed date/month, out-of-range limit, ambiguous name resolution, missing `budget_id` with no default configured | `field`, `candidates` (for ambiguous names) |

The only error that **raises** rather than returning a dict is `MissingTokenError` at server startup (`YNAB_PERSONAL_TOKEN` unset). It surfaces via FastMCP's standard error path so the user sees a clear setup message and the server exits.

## 8. Response Conventions

- **Currency fields** returned as formatted strings. Where the caller may need to sort/compare, include a `_milliunits` sibling (e.g., `balance_milliunits`).
- **Date fields** as ISO `YYYY-MM-DD` strings.
- **IDs** (budget, account, category, payee) included alongside every human name to support follow-up calls.
- **Empty results** return `[]` or an empty structured object, never an error.
- **Field ordering** within each dict is stable (for diff readability): `date`/`id` first, `name`-type fields next, `amount`/`balance` fields last.

## 9. SKILL.md (Portable Skill Manifest)

Contents of `SKILL.md`:

- **Name:** `ynab-financial-assistant`
- **Persona:** "You are a precise financial advisor with direct access to the user's YNAB budget. Answer questions with concrete figures from the data, not generalities. Cite dates and amounts. When the data doesn't support an answer, say so."
- **Rule 1 — Default budget first.** If the user asks a budget question without naming a budget, call the tool without `budget_id`; the server resolves via its default. Only call `list_budgets()` if the server returns `BadInput` with a message about a missing budget.
- **Rule 2 — Prefer `spending_summary` for trend questions.** For "last N months" or "over time" queries, call `spending_summary` once with `group_by='month'` instead of N separate calls.
- **Rule 3 — Resolve names via tools, not guessing.** For account or category names, pass the name string directly to `account` / `category` params — the server substring-matches. Don't guess UUIDs.
- **Rule 4 — Pending transactions may be missing.** YNAB's API excludes pending transactions. If the user asks about a charge from today that doesn't appear, note that it may not have posted yet.
- **Rule 5 — Split transactions.** When a search result has `category_name == "Split"`, that transaction has multiple sub-categorizations and its single `category_name` value is not meaningful on its own. For category-level analysis, rely on `spending_summary` (which handles splits correctly by attributing to the sub-transaction categories).
- **Rule 6 — Refresh on suspected staleness.** If the user says they just edited the budget in the YNAB web app, just imported a transaction, or if a query result looks implausibly stale (e.g., "I paid that yesterday but it doesn't show"), call `refresh_budget_cache()` before answering. Do NOT call it speculatively on every turn — cached data is fresh within the TTL window.
- **Rule 7 — Export for charting and bulk analysis.** When the user wants a chart, trend visualization, or bulk dataset, call `export_transactions` — it writes a CSV/JSON file and returns the path plus a preview row. Then process the file via code (pandas + Plotly for interactive HTML charts, or matplotlib for static images) rather than loading its contents into conversation context. For quick answers or small slices, use `search_transactions` or `spending_summary` instead.

## 10. Testing Strategy

### 10.1 Unit tests (no network)

- **`test_formatting.py`** — milliunit formatter edge cases (zero, negative, very large, None); month/date parsers (valid and invalid inputs).
- **`test_tools.py`** — each tool with a monkey-patched `YNABClient` returning canned payloads. Verify: default budget fallback, name-or-id resolution (match/zero/ambiguous), split transaction handling in `spending_summary`, frequency expansion in `list_scheduled_transactions`, balance projection arithmetic, TTL cache freshness semantics.
- **`test_docstrings.py`** — `fastmcp.Client(mcp)` introspection: every tool's input schema property appears in its docstring, and every docstring-mentioned param exists in the schema. Catches LLM-facing doc drift.

### 10.2 Integration smoke test

- **`tests/smoke_test.py`** — runs against a real PAT (from `.env`). Each tool invoked once against the real budget, response shape checked. Read-only, safe to run.
- Special verification: `twiceAMonth` frequency assumption — compare expanded dates against an actual scheduled transaction's next occurrence.

Smoke test is the primary confidence source; run it after significant changes.

## 11. Reference Implementation

When implementation questions arise (endpoint behavior, payload shapes, error handling idioms, FastMCP tool-decorator usage), consult [ntdef/ynab-mcp](https://github.com/ntdef/ynab-mcp) as a working reference.

- **Stack:** Python, `fastmcp`, `httpx` async, `pydantic`, `respx` tests. Different HTTP client (`httpx` vs our `requests`) and async (vs our sync), but same MCP framework.
- **Scope:** CRUD-shaped (9 tools, includes write operations). Our spec is forensics/forecasting-shaped and read-only. The read-side patterns are directly relevant; the write patterns are out of scope.
- **Useful for:**
  - Endpoint URL construction for `/v1/budgets/{id}/accounts`, `/categories`, `/transactions`, `/months`.
  - `@mcp.tool` decorator usage and `ctx: Context` patterns.
  - `data.<entity>` response envelope unwrap idiom.
- **Do NOT copy:**
  - Raw milliunit pass-through (we format at the tool boundary).
  - Lack of error translation (we return structured errors; they raise).
  - Per-request client construction (we hold a persistent `requests.Session`).
  - Their test approach — we use pure-function + smoke tests, not `respx` HTTP mocking.

## 12. Distribution & Client Compatibility

### Transports

FastMCP supports both transports via `YNAB_MCP_TRANSPORT`:

- **`stdio`** (default) — spawned as a subprocess by the MCP client. No network, no auth. Suitable for all local clients.
- **`http`** — runs as an HTTP/SSE server bound to `YNAB_MCP_HOST:YNAB_MCP_PORT`. Requires `YNAB_MCP_API_KEY`; clients authenticate via `Authorization: Bearer <key>`. Needed for web-based MCP clients that can't spawn local processes.

### Client compatibility matrix

| Client | Transport | Status | Notes |
| --- | --- | --- | --- |
| Claude Code | stdio | Supported | Add to `.mcp.json`. Primary development target. |
| Claude Desktop | stdio | Supported | Add to `claude_desktop_config.json`. PAT in env. |
| Claude.ai (web) | http | Supported | Configure as a remote integration. Requires the HTTP endpoint reachable from Anthropic's infrastructure; for a personal local install that means tunneling (e.g., Cloudflare Tunnel, ngrok). API key must be non-trivial. |
| Other MCP CLI clients | stdio | Supported | Configure per the client's MCP settings. Local stdio. |
| Gemini web (gemini.google.com) | — | Not supported | Google's consumer web product does not expose an MCP client surface as of design time (2026-04-16). Re-evaluate if Google ships MCP support. |

### Auth on HTTP transport

- Server refuses to start in HTTP mode without `YNAB_MCP_API_KEY`.
- Every request must carry `Authorization: Bearer <YNAB_MCP_API_KEY>`. Missing / mismatched → HTTP 401, no tool dispatch.
- API key is server-side; distinct from the YNAB `YNAB_PERSONAL_TOKEN`. Rotating the API key does not affect YNAB access.
- Rate limiting on HTTP is inherited from YNAB's 200/hr/token — no additional per-client throttling.

### Stdio is the primary path

All local clients (Claude Code, Claude Desktop, and other MCP CLI clients) use stdio. HTTP is opt-in for the one remote-web case and can be deferred until actually needed.

## 13. Open Questions & Assumptions

1. **`/budgets/` vs `/plans/` path.** Using `/budgets/` based on live 401 probes (both paths route). If integration testing reveals `/budgets/` is deprecated and drops to 404, swap to `/plans/` — single-file change in `ynab_client.py`.
2. **`twiceAMonth` semantics.** Implemented as a monthly pair (anchor, anchor+15d) with per-month anchor reset to the same day-of-month — see §6.3. Matches community-observed YNAB behavior but not publicly documented. Smoke test verifies against a real scheduled transaction.
3. **Transfer projection sign convention.** Assumed transfer debits one account and credits another with equal magnitude, opposite sign. Verified by the `transfer_account_id` field on the scheduled transaction.
4. **Non-USD budgets.** Currency formatting is hardcoded USD. Non-USD budgets will render amounts with a `$` prefix regardless. Accepted limitation; no localization planned.
5. **Cache eviction on write.** Not relevant — read-only server. If writes are added later, cache must be invalidated post-write.
6. **Rate-limit sharing across tools.** All tools share one rate-limit bucket per process. If multiple clients connect to the same server process, they share the budget. Acceptable for a single-user local server.

## 14. Non-Goals (Explicit)

- Pagination (YNAB doesn't paginate; `since_date` + TTL cache are the only knobs).
- OAuth flow (PAT is simpler and sufficient for personal use).
- Webhook / push model (MCP is request/response).
- Multi-user, multi-tenant deployment.
- UI/frontend of any kind.
- Full data backup / export-everything tooling (the `export_transactions` tool produces query-shaped slices, not a full archive).
- Chart generation inside the MCP server. The server produces data; charts are rendered downstream (pandas + Plotly / matplotlib, Jupyter, Streamlit). See §9 Rule 7.
- Gemini web UI support (no MCP client in Google's consumer web product as of design time; re-evaluate later).
- Budget edits, transaction edits, anything write-side.
