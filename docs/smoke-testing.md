# Smoke Testing the YNAB MCP Server

Self-contained walkthrough for validating the server against a real YNAB PAT before wiring it into Claude Code. Written to be picked up in a fresh conversation after compaction.

**Audience:** John (the tool's owner).
**Time budget:** 15-30 minutes for the initial run. Each subsequent run is 1-2 minutes.
**Prerequisite:** A YNAB subscription with at least one budget containing recent activity (ideally including one scheduled transaction and one split transaction).

---

## Context summary (for fresh sessions)

This project is a personal Python MCP server at `c:/Work/YNAB_mcp/`. 11 read-only tools over the YNAB v1 API. Built 2026-04-16 via the brainstorm → plan → subagent-driven workflow. 138 unit tests pass but those use a `FakeClient` stub; they don't hit real YNAB. This document is the first-time validation against the real API.

Key references:
- **Spec:** `docs/superpowers/specs/2026-04-16-ynab-mcp-forensics-design.md`
- **Plan:** `docs/superpowers/plans/2026-04-16-ynab-mcp-forensics.md`
- **Design decisions:** `docs/decisions.md`
- **Known limitations:** `README.md` (Known limitations section)
- **Smoke test script:** `tests/smoke_test.py`

The script itself is intentionally linear: construct a `ToolContext`, then call each of the 11 tools once, printing a JSON-formatted summary. No assertions — you eyeball the output.

---

## Phase 1: Pre-flight checklist

Run these in order; each should succeed before moving on.

### 1.1 Working directory

```bash
cd c:/Work/YNAB_mcp
pwd    # should print the YNAB_mcp path
```

### 1.2 Python version

```bash
python --version
```

Expected: Python 3.10 or later. Development was done on 3.14; anything from 3.10 onward should work.

### 1.3 Dependencies installed

```bash
python -m pip install -e ".[test]"
```

Expected tail: `Successfully installed ynab-mcp-0.1.0 ...` (or "Requirement already satisfied" if re-running).

### 1.4 Unit tests still green

```bash
YNAB_PERSONAL_TOKEN=fake python -m pytest 2>&1 | tail -3
```

Expected: `138 passed in X.XXs`. If any fail, STOP and investigate — do not proceed to real-API smoke until unit tests are green.

### 1.5 YNAB Personal Access Token

1. Open <https://app.ynab.com/settings/developer> in your browser.
2. If you don't already have a token: click "New Token", enter your YNAB password, copy the token string that appears.
3. You now have a PAT. It's a long hex string. Treat it like a password.

### 1.6 `.env` file configured

Copy the template and edit:

```bash
cp .env.example .env
```

Edit `.env` and set at minimum:

```text
YNAB_PERSONAL_TOKEN=your_pat_string_here
YNAB_DEFAULT_BUDGET_ID=last-used
```

The literal string `last-used` is a YNAB API feature meaning "the budget I most recently used in the YNAB web app." This avoids needing to hard-code a budget UUID.

Leave the other env vars at their defaults.

### 1.7 .env loading on Windows Bash

Python doesn't auto-read `.env`. There are three options:

**Option A (simplest): inline env vars on the command line.**

```bash
YNAB_PERSONAL_TOKEN=your_pat YNAB_DEFAULT_BUDGET_ID=last-used python tests/smoke_test.py
```

**Option B: export once per shell session.**

```bash
export YNAB_PERSONAL_TOKEN=your_pat
export YNAB_DEFAULT_BUDGET_ID=last-used
python tests/smoke_test.py
```

**Option C: use `python-dotenv` (if you'd rather not re-export):**

```bash
pip install python-dotenv
python -c "from dotenv import load_dotenv; load_dotenv(); import tests.smoke_test as s; s.main()"
```

Option B is least error-prone across multiple runs.

---

## Phase 2: Run the smoke test

### 2.1 Execute

With the env vars exported per Phase 1.7:

```bash
cd c:/Work/YNAB_mcp
python tests/smoke_test.py
```

Expected runtime: 2-8 seconds on a first run. Subsequent runs within 5 minutes are faster because the TTL cache warms.

Expected tail: `✅ Smoke test complete.`

### 2.2 If the first run fails

Check errors in order of likelihood:

- **`MissingTokenError: YNAB_PERSONAL_TOKEN is not set`** — the env var didn't make it into the Python process. Re-do Phase 1.7.
- **`InvalidTokenError: YNAB rejected the token`** — the PAT is wrong, expired, or revoked. Regenerate at <https://app.ynab.com/settings/developer>.
- **`NotFoundError: YNAB resource not found at /budgets`** — rare, but this would mean `/budgets/` as an alias was removed (§13 Open Questions item 1 in the spec). Fix: in `ynab_client.py`, change the constant `YNAB_API_BASE` from `"https://api.ynab.com/v1"` to use `/plans/` paths everywhere. This would be a follow-up implementation task — STOP and let me know.
- **`UpstreamError ... Unexpected 400`** — YNAB API returning a validation error. Likely means a request param is wrong (e.g., a bad `since_date` format). Check the traceback; file path should point to `ynab_client.py`.
- **`RateLimitError`** — if you're re-running many times in an hour. Wait an hour and try again.
- **`ConnectionError` / network timeout** — check VPN / network. Retry.

---

## Phase 3: Per-tool verification

Scan each section of the smoke-test output and verify the result is plausible. This is the core of the smoke test — no assertions, just human eyeballing against what you know about your real budget.

### 3.1 `list_budgets`

**Expected shape:** A JSON array of objects with `id`, `name`, `last_modified_on`, `currency_iso_code`.

**Pass criteria:**

- [ ] At least one budget appears.
- [ ] The names match budgets you recognize in the YNAB web app.
- [ ] `currency_iso_code` shows `"USD"` (or your actual currency — note: display formatting is hardcoded `$` regardless).

### 3.2 `list_accounts`

**Expected shape:** Array of objects: `id`, `name`, `type`, `on_budget`, `closed` (bool), `balance` (formatted string), `cleared_balance`, `uncleared_balance`.

**Pass criteria:**

- [ ] Account count and names match your YNAB web app (only non-closed, non-deleted shown by default).
- [ ] `balance` values look right for each account. Format should be `$X.XX` (or `-$X.XX` for debt/credit-card accounts showing payable).
- [ ] `on_budget` is correctly `true` for budget accounts, `false` for tracking/investment accounts.

### 3.3 `list_categories`

**Expected shape:** `{"groups": [{"group_name": str, "categories": [...]}, ...]}` where each category has `id`, `name`, `budgeted`, `activity`, `balance`, `balance_milliunits` (int), `overdrawn` (bool).

**Pass criteria:**

- [ ] `group_count` in the printed output is a small positive number (typically 3-10 top-level groups in a normal budget).
- [ ] `first_group` shows a group name you recognize (e.g., "Everyday", "Monthly", "Goals").
- [ ] System groups are **NOT** in the output: `Credit Card Payments`, `Internal Master Category`, `Hidden Categories`.
- [ ] A category you know is overdrawn this month has `"overdrawn": true`. A category with positive balance has `"overdrawn": false`.

### 3.4 `find_last_transactions`

**Expected shape:** Array of objects: `date`, `payee_name`, `memo`, `category_name`, `account_name`, `amount` (formatted), `cleared` (bool), `approved` (bool).

**Pass criteria** (using the default query `"a"` which should match many things):

- [ ] 3 results appear (the limit was set to 3).
- [ ] Dates are within the last 365 days and in descending order.
- [ ] The transactions look real — you can recognize them in your YNAB history.
- [ ] `amount` is formatted as `$X.XX` or `-$X.XX`. Outflows show as negative; inflows as positive.
- [ ] If `cleared` is `true` the transaction is cleared or reconciled in YNAB; `approved` matches YNAB's approval state.

### 3.5 `search_transactions` (last 30 days, limit 3)

**Expected shape:** Same as `find_last_transactions`.

**Pass criteria:**

- [ ] 3 results (or fewer, if you have <3 transactions in the last 30 days).
- [ ] All dates are within the last 30 days.
- [ ] No query filter was applied, so this is just "recent transactions sorted by date desc".

### 3.6 `spending_summary` (last 3 months by month)

**Expected shape:** `{"group_by": "month", "start_date": ..., "end_date": ..., "rows": [{"key": "YYYY-MM", "total": str, "total_milliunits": int, "count": int}, ...], "grand_total": str, "grand_total_milliunits": int, "inflow_total": str, "inflow_total_milliunits": int}`.

**Pass criteria:**

- [ ] 3 rows (one per month) or fewer if 3 months isn't quite 3 calendar months.
- [ ] `key` values are `YYYY-MM` format in chronological order.
- [ ] `total` is outflow-positive (spending shows as a positive dollar amount).
- [ ] `grand_total` approximately equals the sum of the row totals.
- [ ] `inflow_total` is your approximate 3-month paycheck/income — if you see zero here but you have income, something's wrong with income-group detection (see §6.9 and decisions.md).
- [ ] Grand total is not wildly off from your actual 3-month spending (eyeball check; you know your own budget).
- [ ] **Negative totals in individual rows are OK** — means refunds exceeded spending in that month, which is rare but valid.

### 3.7 `get_month_budget` (current)

**Expected shape:** `{"month": "YYYY-MM-01", "income": str, "budgeted": str, "activity": str, "to_be_budgeted": str, "age_of_money": int | null, "categories": [{"name": str, "group": str, "budgeted": str, "activity": str, "balance": str, "overdrawn": bool}, ...]}`.

**Pass criteria:**

- [ ] `month` is the first day of the current month, ISO format.
- [ ] `income`, `budgeted`, `activity`, `to_be_budgeted` look right vs. your current YNAB month.
- [ ] `age_of_money` is an integer (days) or `null` if YNAB hasn't computed it yet.
- [ ] Category count matches roughly what YNAB shows (deleted/hidden excluded).

### 3.8 `list_scheduled_transactions` (30 days ahead)

**Expected shape:** Array of objects: `occurs_on` (date), `payee_name`, `category_name`, `account_name`, `amount` (formatted), `amount_milliunits` (int), `frequency` (enum), `memo`.

**Pass criteria:**

- [ ] Count matches approximately what you'd expect — paychecks, subscriptions, bills that will fire in the next 30 days.
- [ ] `occurs_on` dates are ascending.
- [ ] `frequency` values are from the 13-value YNAB enum: `never`, `daily`, `weekly`, `everyOtherWeek`, `twiceAMonth`, `every4Weeks`, `monthly`, `everyOtherMonth`, `every3Months`, `every4Months`, `twiceAYear`, `yearly`, `everyOtherYear`.
- [ ] A weekly-recurring transaction shows up ~4 times in a 30-day window.
- [ ] A monthly-recurring one shows up 1 time (or 2 if its anchor date falls near a month boundary).

### 3.9 `project_account_balance` (30 days ahead)

**Expected shape:** Array of per-account objects: `account_id`, `account_name`, `starting_balance`, `starting_balance_milliunits`, `ending_balance`, `ending_balance_milliunits`, `min_balance`, `min_balance_milliunits`, `min_balance_date`, `below_zero` (bool), `below_zero_first_date` (date or null), `applied_transaction_count` (int).

**Pass criteria:**

- [ ] One row per on-budget, non-closed, non-deleted account. (Closed accounts and off-budget accounts like tracking-only investment accounts are excluded.)
- [ ] `starting_balance` matches the corresponding `balance` field from §3.2 `list_accounts`.
- [ ] `ending_balance = starting_balance + (sum of amounts from scheduled transactions affecting this account in the window)`. For a checking account: if you know your paycheck and rent cycle, the projection should be in the right ballpark.
- [ ] `min_balance_date` is either "today" (if no scheduled transactions hit the account) or a date within the 30-day window.
- [ ] `below_zero` is only `true` if the projection actually dips below zero; `below_zero_first_date` is then populated.
- [ ] `applied_transaction_count` is the count of scheduled-transaction occurrences applied to that account.
- [ ] Accounts with transfers should show both sides reflected — a monthly auto-transfer from checking to savings should decrease checking's ending balance by X and increase savings' ending balance by X, where X is the transfer amount × occurrences in the window.

### 3.10 **`twiceAMonth` verification** (critical)

This is the section where the smoke test does custom introspection. The script calls `list_scheduled_transactions(days_ahead=75)` and prints a frequency-count histogram plus any `twiceAMonth` occurrences found.

**Pass criteria:**

- [ ] Frequency-count histogram shows `twiceAMonth` if your budget has any semi-monthly scheduled transactions. If you don't have any, this check is a no-op and that's fine.
- [ ] For each `twiceAMonth` hit printed, cross-reference against the YNAB web app:
  - In YNAB web, go to the scheduled transaction.
  - Check the dates it's projected to fire over the next ~2.5 months.
  - The smoke-test output for that transaction's `occurs_on` values should match exactly.
- [ ] **If the dates don't match YNAB's:** this is the biggest risk in the whole project (see `docs/decisions.md` — "twiceAMonth semantics are community-observed, not officially documented"). STOP and compare. The fix lives in `frequency.py::_expand_twice_a_month`. Let me know what the real YNAB behavior was; we'll revisit the algorithm.

### 3.11 `export_transactions` (last 30 days, CSV)

**Expected shape:** `{"path": str, "format": "csv", "count": int, "truncated": bool, "file_size_bytes": int, "columns": [...], "first_row_preview": {...}}`.

**Pass criteria:**

- [ ] `path` is an absolute path under `c:/Work/YNAB_mcp/exports/` (created if needed).
- [ ] `count` approximately matches your 30-day transaction count.
- [ ] `truncated` is `false` (you shouldn't have >10,000 transactions in 30 days).
- [ ] `columns` includes at minimum `date`, `amount`, `amount_milliunits`, `payee_name`, `category_name`, `account_name`, `memo`, `cleared`, `approved`.
- [ ] `first_row_preview` looks like a real transaction.
- [ ] Open the CSV file in Excel / VS Code / cat — verify header row is present, rows look reasonable, amounts show as `-4.25` (negative numbers with minus sign, NOT parentheses).
- [ ] Booleans show as lowercase `true` / `false`. Nulls show as empty fields.

### 3.12 `refresh_budget_cache`

**Expected shape:** `{"budget_id": str, "cleared": [str, ...]}`.

**Pass criteria:**

- [ ] `budget_id` matches the UUID of your default budget (or the literal string `"last-used"` if you used that).
- [ ] `cleared` lists at least a few entity-type families: `"accounts"`, `"categories"`, `"transactions"`, `"scheduled_transactions"` — which ones depend on what was cached at the time (everything touched earlier in the smoke test, basically).

---

## Phase 4: Real-world validation questions

After the automated smoke test passes, try answering these about your actual budget by inspecting the smoke output and cross-checking YNAB:

1. **Does `list_accounts` show your correct current balance on a checking account?** Compare to YNAB web directly.
2. **Does `spending_summary` for the current month have a `grand_total` close to your actual month-to-date spending?** ±5% is fine (the smoke test's 3-month window may span partial months).
3. **Does `project_account_balance` for 30 days forward give a plausible ending balance on your main checking?** Mentally add your known paychecks minus known bills over the next 30 days; the projection should be within ~10% of that.
4. **Does `list_scheduled_transactions` match the Upcoming view in YNAB's web app?** The count and top items should be similar.

If any of these are significantly off, flag it. The most likely culprits are:
- Income detection (category-group name not matching `Inflow: Ready to Assign` — YNAB's naming varies by budget age).
- Transfer handling (if a scheduled transfer is being double-counted or missed).
- `twiceAMonth` frequency expansion on a specific scheduled transaction.

---

## Phase 5: Connect to Claude Code (end-to-end)

Once smoke testing passes, configure Claude Code to use the server.

### 5.1 Edit `.mcp.json`

In your Claude Code workspace — typically at the repo root or at `~/.claude/.mcp.json` — add:

```json
{
  "mcpServers": {
    "ynab": {
      "command": "python",
      "args": ["c:/Work/YNAB_mcp/server.py"],
      "env": {
        "YNAB_PERSONAL_TOKEN": "your_pat_here",
        "YNAB_DEFAULT_BUDGET_ID": "last-used"
      }
    }
  }
}
```

### 5.2 Restart Claude Code

Close and reopen the workspace; the MCP server registers on startup.

### 5.3 End-to-end validation queries

Ask Claude Code (in order — each should succeed):

1. **"What YNAB tools do you have?"** — expect an enumeration of the 11 tools with short descriptions matching their docstrings. If any are missing or show underscores (e.g., `_list_budgets`), something's wrong with the `@mcp.tool(name="...")` registration in `server.py`.
2. **"When did I last eat at Chipotle?"** (or substitute a payee you know exists in your last 365 days of transactions). Expect Claude to call `find_last_transactions(query="chipotle")` and report one or more real transactions.
3. **"How much did I spend on groceries in each of the last 3 months?"** Expect Claude to call `spending_summary(start_date=..., end_date=..., group_by="month", filter_category="Groceries")` and produce a 3-row breakdown.
4. **"Are any of my accounts at risk of going below zero in the next 30 days?"** Expect Claude to call `project_account_balance(through_date=...)` and summarize any accounts where `below_zero=true`.
5. **"Export last 12 months of transactions so we can chart category spending."** Expect Claude to call `export_transactions(...)` then write a Python script using pandas + Plotly to generate an interactive HTML chart. The chart path should open in your browser with hoverable/zoomable category bars or pie slices.

If any of these fail in a way that unit tests didn't catch, flag it — that's a real issue with either live API behavior or LLM tool-selection reasoning.

---

## Phase 6: Sign-off criteria

Smoke testing is complete when all of the following are true:

- [ ] All 12 sections in Phase 3 pass.
- [ ] At least 3 of the 5 queries in Phase 5.3 succeed end-to-end in Claude Code.
- [ ] `twiceAMonth` verification (§3.10) matches real YNAB behavior, OR you have no `twiceAMonth` scheduled transactions (in which case the check is a no-op).
- [ ] The first committed version (your single commit) is in place. See `docs/proposed-commits.md` for a suggested commit message.

---

## Troubleshooting reference (condensed)

| Symptom | Most likely cause | Where to look |
|---|---|---|
| `MissingTokenError` at startup | Env var not exported | Phase 1.7 |
| `InvalidTokenError` on first call | Bad PAT | Regenerate at app.ynab.com |
| `NotFoundError` on `/budgets` | `/budgets/` alias retired by YNAB | Spec §13 #1; swap to `/plans/` |
| `RateLimitError` | Too many runs within an hour | Wait 1 hour; client-side tracker is not implemented per design |
| Empty `list_categories` result | All groups filtered out (system-only budget) | Improbable; check `_SYSTEM_CATEGORY_GROUPS` |
| Wrong `twiceAMonth` dates | Algorithm mismatch vs real YNAB | `frequency.py::_expand_twice_a_month`; see decisions.md |
| `spending_summary` has negative grand_total | Net inflow in expense categories exceeded outflow | Unusual but valid; see spec §5.5 |
| Non-USD amounts show as `$` | Known limitation (hardcoded USD) | README "Known limitations" |
| CSV export columns missing expected field | `fields=` was passed filtering them out | Pass `fields=None` (default) |
| Claude Code shows no YNAB tools after restart | `.mcp.json` path or env var wrong | Check paths, restart again |
| LLM asks "which budget?" every call | `YNAB_DEFAULT_BUDGET_ID` not set or misread | Verify env var propagates through `.mcp.json` "env" block |

---

## If you want to pick up from here in a fresh conversation

Start the conversation with:

> I'm picking up smoke testing of the YNAB MCP server. The walkthrough is at `docs/smoke-testing.md`. I'm at Phase [N, section X.Y].

I (or a fresh me) will have the full context via the project + user memories and can help you with specific failures or verification questions from there.
