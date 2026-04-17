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

## Phase 0: First-time setup

Do these once per machine. Skip this whole phase on subsequent runs — the Windows user env vars persist and the PAT doesn't need to be regenerated.

### 0.1 YNAB Personal Access Token

1. Open <https://app.ynab.com/settings/developer> in your browser.
2. If you don't already have a token: click "New Token", enter your YNAB password, copy the token string that appears.
3. You now have a PAT. It's a long hex string. Treat it like a password.

### 0.2 Set the env vars

Python doesn't read `.env` automatically. Pick one approach:

#### Option A — Windows user env vars (recommended for personal use)

Sets `YNAB_PERSONAL_TOKEN` and `YNAB_DEFAULT_BUDGET_ID` at the Windows user level, so they're available in every new shell, in Claude Code, Claude Desktop, Gemini CLI — anywhere that inherits your environment. No `.env` file to manage, nothing to accidentally commit, no `"env"` block needed in `.mcp.json` later.

PowerShell (run once):

```powershell
[Environment]::SetEnvironmentVariable("YNAB_PERSONAL_TOKEN", "your_pat_here", "User")
[Environment]::SetEnvironmentVariable("YNAB_DEFAULT_BUDGET_ID", "last-used", "User")

# Also set for THIS shell so you don't have to reopen:
$env:YNAB_PERSONAL_TOKEN = "your_pat_here"
$env:YNAB_DEFAULT_BUDGET_ID = "last-used"
```

`last-used` is a YNAB API sentinel meaning "the budget I most recently used in the YNAB web app" — avoids needing to hard-code a budget UUID. If you prefer to pin a specific budget, use its UUID from `list_budgets()` output instead; the `id` field, not the `name` field.

GUI alternative: Start → search "environment variables" → "Edit the system environment variables" → Environment Variables button → User variables → New. Add both there.

Verify (in a **new** PowerShell window, to confirm persistence):

```powershell
echo $env:YNAB_PERSONAL_TOKEN
echo $env:YNAB_DEFAULT_BUDGET_ID
```

Both should print their values. If `YNAB_PERSONAL_TOKEN` is blank, the user-level setenv didn't persist — try the GUI route.

To rotate or unset later:

```powershell
[Environment]::SetEnvironmentVariable("YNAB_PERSONAL_TOKEN", $null, "User")
```

#### Option B — Session-only env vars

If you'd rather not persist the PAT at the user level (e.g., shared machine), set per-session (you'll re-do this every new shell):

PowerShell:

```powershell
$env:YNAB_PERSONAL_TOKEN = "your_pat"
$env:YNAB_DEFAULT_BUDGET_ID = "last-used"
```

Git Bash:

```bash
export YNAB_PERSONAL_TOKEN=your_pat
export YNAB_DEFAULT_BUDGET_ID=last-used
```

#### Option C — `.env` + `python-dotenv`

Project-local `.env` file. Still gitignored:

```powershell
cp .env.example .env
# Edit .env and set YNAB_PERSONAL_TOKEN + YNAB_DEFAULT_BUDGET_ID
pip install python-dotenv
python -c "from dotenv import load_dotenv; load_dotenv(); import tests.smoke_test as s; s.main()"
```

The extra `python-dotenv` bootstrap command is awkward, which is why Option A is the recommendation for a personal tool.

#### Behavior when `YNAB_DEFAULT_BUDGET_ID` is unset

Optional; not a failure. Every tool call without an explicit `budget_id` parameter returns a structured `BadInput` error prompting the LLM to call `list_budgets()` first. The LLM handles this transparently per [SKILL.md](../SKILL.md) Rule 1, at the cost of one extra round-trip per conversation. Setting it (even to `"last-used"`) avoids the extra call.

---

## Phase 1: Pre-flight checklist

Run these in order; each should succeed before moving on. Everything here is a verification check — no setup side-effects.

### Shell choice

Commands in this document show **PowerShell** as primary (native Windows shell) with **Git Bash** alternatives where the syntax differs. Both work for this project; pick one and stay with it in a given session.

Quick reference for the handful of commands that actually differ between the two:

| Operation | PowerShell | Git Bash |
| --- | --- | --- |
| Set env var (session-persistent) | `$env:VAR = "value"` | `export VAR=value` |
| Inline env var + command | `$env:VAR = "value"; command` | `VAR=value command` |
| Get last N lines of output | `... \| Select-Object -Last N` | `... \| tail -N` |
| Copy file | `Copy-Item a b` (or `cp` alias) | `cp a b` |
| Change directory | `cd c:/path` (works in both) | `cd c:/path` |

Everything else (`python`, `pytest`, `file`, `unix2dos`, `ls`, etc.) is syntactically identical in both shells, so pretend the rest of the commands are shell-agnostic.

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

**PowerShell:**

```powershell
$env:YNAB_PERSONAL_TOKEN = "fake"
python -m pytest
```

**Git Bash:**

```bash
YNAB_PERSONAL_TOKEN=fake python -m pytest 2>&1 | tail -3
```

Expected summary line near the bottom: `138 passed in X.XXs`. If any fail, STOP and investigate — do not proceed to real-API smoke until unit tests are green.

### 1.5 Env vars visible to this shell

Confirm the env vars from Phase 0.2 are actually populated in the shell you're about to run the smoke test in:

```powershell
echo $env:YNAB_PERSONAL_TOKEN
echo $env:YNAB_DEFAULT_BUDGET_ID
```

Expected: the PAT value (or a prefix you recognize) and `last-used` (or your specific UUID).

If `YNAB_PERSONAL_TOKEN` is blank: either this is a shell window that was open before you ran Phase 0.2 Option A (open a new one), or you used Option B and haven't re-set per-session (re-run Option B), or you used Option C and need the `python-dotenv` wrapper.

---

## Phase 2: Run the smoke test

### 2.1 Execute

```powershell
cd c:/Work/YNAB_mcp
python tests/smoke_test.py
```

Expected runtime: 2-8 seconds on a first run. Subsequent runs within 5 minutes are faster because the TTL cache warms.

Expected tail: `✅ Smoke test complete.`

### 2.2 If the first run fails

Check errors in order of likelihood:

- **`MissingTokenError: YNAB_PERSONAL_TOKEN is not set`** — the env var didn't make it into the Python process. If you used Phase 0.2 Option A, open a new PowerShell window (user-scope env vars don't retroactively appear in windows that were already open). Re-verify with `echo $env:YNAB_PERSONAL_TOKEN`.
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

### 5.1 Register the MCP server at user scope

Use the Claude Code CLI to register the server once at user scope so it's available in every Claude Code workspace, not just `YNAB_mcp/`. The CLI creates/edits the user config for you; no need to hand-author a JSON file.

PowerShell:

```powershell
claude mcp add ynab --scope user -- python c:/Work/YNAB_mcp/server.py
```

The `--` separator tells the CLI that everything after is the command + args for the server (prevents the `c:/...` path from being parsed as a flag).

Because Phase 0.2 Option A set your `YNAB_PERSONAL_TOKEN` and `YNAB_DEFAULT_BUDGET_ID` at the Windows user level, Claude Code inherits them automatically — no `-e KEY=VALUE` flags needed in the command.

Verify:

```powershell
claude mcp list
```

Expected: `ynab: python c:/Work/YNAB_mcp/server.py - ✓ Connected` (or similar shape, with scope `user`).

To remove or re-register later:

```powershell
claude mcp remove ynab --scope user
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
| --- | --- | --- |
| `MissingTokenError` at startup | Env var not set, or was set in a prior shell window | Phase 0.2 / 1.5 |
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
