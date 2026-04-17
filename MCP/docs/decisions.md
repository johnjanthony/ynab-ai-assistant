# Design Decisions & Implementation Notes

Captures the *why* behind choices that aren't obvious from reading the code. Things already in the spec (§13 Open Questions, §14 Non-Goals) aren't repeated here — this file is for decisions that were made during design/implementation and don't have an obvious home elsewhere.

## YAGNI cuts from the initial design

These were in the first draft of the spec and got cut before or during implementation. Recorded here so a future revisit knows they were deliberately chosen out, not missed.

### Delta sync (`server_knowledge`) → plain TTL cache

**Was considered:** Using YNAB's `last_knowledge_of_server` delta-sync mechanism to refresh cached data with only the records that changed since the last fetch. Requires tombstone merging (`deleted: true` entries) and per-entity-type sequence number tracking.

**Cut because:** Personal single-user usage never approaches YNAB's 200 req/hr rate limit, and the TTL cache (with superset reuse for `/transactions`) gives ~80% of the latency benefit for ~20% of the code. Delta sync would add ~80 lines of merge logic and a tombstone-handling surface to test.

**Re-adopt if:** Ever shipping this to a multi-user context, or if a long-lived HTTP-mode deployment starts hitting the rate limit.

### Client-side rate limit tracker

**Was considered:** A sliding 60-minute deque of request timestamps, refusing to issue a 201st request within the hour with a client-side `RateLimit` error instead of waiting for YNAB's 429.

**Cut because:** Not reachable in practice. The retry/backoff on YNAB's 429 handles any real rate-limit event. Tracker would be dead code for this deployment.

### `responses` library for HTTP mocking

**Was considered:** Using `responses` (the `requests` equivalent of `respx`) to mock YNAB responses at the transport layer for unit tests — verifies URL construction, auth headers, query params, retry sequencing.

**Cut because:** For a personal tool, a manual smoke test against a real PAT (`tests/smoke_test.py`) is more trustworthy than a wall of mocked HTTP tests. Unit tests monkey-patch the `YNABClient` methods directly with a `FakeClient` stub in `tests/conftest.py`. That plus the smoke test covers the real failure modes.

**Re-adopt if:** Ever pursuing high unit-test coverage without access to a real PAT (e.g., CI that doesn't have credentials).

### Full 10-type error taxonomy → 5 tool-returned types

**Was considered:** Separate error types for `MissingBudget`, `BudgetNotFound`, `SubscriptionProblem`, `PermissionDenied` on top of the base five.

**Cut because:** The LLM doesn't meaningfully branch on `SubscriptionProblem` vs `PermissionDenied` — both mean "you can't do this right now, tell the user." Collapsing to `InvalidToken`, `NotFound`, `RateLimit`, `UpstreamError`, `BadInput` is easier to explain and reason about. `MissingBudget` collapsed into `BadInput` with a clear message. `BudgetNotFound` collapsed into `NotFound` with a `resource` field.

### Currency format localization

**Was considered:** Formatting amounts per the budget's `currency_format` object (`iso_code`, `symbol_first`, `decimal_digits`, `decimal_separator`, `group_separator`, `currency_symbol`, `display_symbol`).

**Cut because:** Personal use, USD budget. Non-USD users would see numeric amounts with a `$` prefix, which is wrong but functional. `list_budgets` surfaces `currency_iso_code` for reference.

**Re-adopt if:** Ever used with a non-USD budget and the `$` prefix becomes annoying enough to fix.

### Overdrawn warning rule in SKILL.md

**Was considered:** Rule 2: "If a category's `overdrawn` flag is `true`, prefix mentions of that category with **⚠️ OVERDRAWN** in bold."

**Cut because:** Too prescriptive. The `overdrawn` flag is still present in tool output as informational signal; the LLM can choose to mention it contextually. Forcing a specific format is an agent-behavior preference, not a correctness rule.

### `ctx.info()` progress logging

**Deferred, not cut.** The spec called for FastMCP `ctx.info(...)` messages on `find_last_transactions` (widening to 3 years), `spending_summary` (aggregating N transactions), and `project_account_balance` (projecting M accounts).

**Deferred because:** Requires threading FastMCP's `Context` parameter through `ToolContext` and every tool function. Visible only when operations are slow, which happens infrequently for personal-scale budgets. Add back if any of those operations feel silent on a real budget.

### `refresh_budget_cache` as cache-clear, not delta-refresh

**Follow-on from the delta-sync cut.** With only a TTL cache, there's no delta to refresh — the tool just drops cache entries for the budget; the next tool call that needs data refetches fresh. Semantically equivalent to a forced refresh from the user's POV.

## Algorithmic decisions that matter

### `twiceAMonth` / `_expand_fixed_months` anchor-to-original-day

**The bug that almost shipped:** The first implementation chained month arithmetic: `current = current + relativedelta(months=+1)` from the previous occurrence. This drifts on 31-day-anchored transactions: Jan 31 → Feb 28 → Mar 28 (should be Mar 31) → Apr 28 → ...

**Caught by:** Contradictory test expectations in the plan — the monthly test expected Mar 31, the `twiceAMonth` test expected Mar 28. Once the contradiction was visible, the correct behavior was obvious.

**The fix:** Compute each occurrence from the original `start` anchor using `start + relativedelta(months=step*i)` for `i = 0, 1, 2, ...`. `relativedelta` clamps to the last valid day (e.g., Jan 31 + 1mo = Feb 28), but i=2 from Jan 31 returns to Mar 31 because the offset is from the start, not the previous result.

**Applies to:** `monthly`, `everyOtherMonth`, `every3Months`, `every4Months`, `twiceAYear`, `yearly`, `everyOtherYear`, and `twiceAMonth` — all month-based frequencies.

**Caveat:** `twiceAMonth` is still community-observed-only — YNAB's public API docs don't specify exact semantics. The smoke test's `twiceAMonth verification` section is the ground-truth check against real YNAB behavior.

### TTL cache superset-reuse must inherit source timestamp

**Bug caught during review:** Originally, when a narrower `since_date` query was served by filtering a wider cached entry, the filtered result was cached under the narrower key with a **fresh** `time.monotonic()` timestamp. This violated the TTL guarantee — filtered data could be served up to 2×TTL old: the wider fetch was 299s old at filter time, the filtered result then lived another 300s as "fresh".

**Fix:** `_cache_put_at` helper that sets `fetched_at` to a caller-provided value (the wider entry's timestamp). The filtered entry inherits its source's age.

**Where to look:** `ynab_client.py` — `_cache_put_at` and the inlined TTL check in `get_transactions_since`'s superset branch.

### Net-by-category semantics for `spending_summary`

For `group_by='category'` or `'payee'`, positive-amount transactions (refunds) in an expense category **reduce** the category's outflow rather than being counted as inflow. Example: $200 Amazon charge + $50 Amazon refund to "Household" → Household net outflow = $150.

**Not-net scenarios:**
- **Income transactions** (categories named `Inflow: Ready to Assign` or `Inflow: For Next Month`, regardless of which group they live under) are excluded from `rows` entirely and sum into `inflow_total_milliunits`. See the post-smoke-test adjustment below for why the detection is by category name rather than group name.
- **Transfers** (any transaction with a non-null `transfer_account_id`) are excluded from both `rows` and `inflow_total`.
- **For `group_by='month'`** the parent amount is used; splits collapse.

**Sign convention:** final display is outflow-positive (flipped once at the end). A net-refund category shows a negative `total` — intentional.

## Post-smoke-test adjustments

First run of the smoke test against a real YNAB budget surfaced three bugs that unit tests couldn't catch because the fake fixtures happened to match the implementation's (incorrect) assumptions. Fixed in-session on 2026-04-17 before the first commit.

### Income detection by category name, not group name

**What was wrong:** `_income_category_ids` in `tools/forensics.py` matched against category **group** names (`"Inflow: Ready to Assign"`, `"Income v1"`, `"Income v2"`). In real YNAB, `Inflow: Ready to Assign` is the **category** name; it lives under a system-internal group called `Internal Master Category`. So the matcher returned an empty set, no income was excluded, and `spending_summary.inflow_total` was always `$0.00` with income amounts getting rolled into monthly/category rows (which produced negative monthlies after the outflow-positive sign flip).

**Why tests missed it:** the fake-budget fixture in `test_spending_summary_excludes_income` used a group literally named `"Inflow: Ready to Assign"` containing a category named `"Ready to Assign"`. The test passed because the fake matched the (wrong) code.

**Fix:** Match by CATEGORY name via `_INCOME_CATEGORY_NAMES = {"Inflow: Ready to Assign", "Inflow: For Next Month"}`, iterating all categories across all groups. Test fixture updated to match real YNAB structure (group = `"Internal Master Category"`, category = `"Inflow: Ready to Assign"`).

**Lesson:** when writing fakes for external APIs, use at least one real response as the structural ground truth. "Make the fake fit the spec" is not enough if the spec wasn't derived from real data.

### Credit-card / debt accounts are never flagged `below_zero`

**What was wrong:** `project_account_balance` flagged `below_zero: true` whenever `min_balance < 0`. Credit cards (and loan accounts) have naturally negative balances — that's just "you owe this much," not "you've overdrawn." Flagging every credit card as "at risk" in the projection defeats the signal.

**Fix:** Added `_DEBT_ACCOUNT_TYPES = {"creditCard", "lineOfCredit", "mortgage", "autoLoan", "studentLoan", "medicalDebt", "personalLoan", "otherDebt"}` in `tools/forecasting.py`. For accounts of those types, `below_zero` is always `False` and `below_zero_first_date` is always `None` regardless of the projected balance. `min_balance` / `min_balance_milliunits` still report the actual value so the caller can see the trend.

### `get_month_budget` filters `Internal Master Category`, keeps `Credit Card Payments`

**What was wrong:** The month view included entries like `Deferred Income SubCategory` from the system-internal `Internal Master Category` group. Clutter with no user-facing meaning.

**Why not filter ALL system groups (like `list_categories` does)?** `Credit Card Payments` IS user-relevant in a retrospective month view — answers "did I pay my Savor card this month?" Different filter policy for different tool purposes: `list_categories` (for current-month planning) suppresses CC payments; `get_month_budget` (for retrospective review) keeps them.

**Fix:** `_MONTH_VIEW_SKIP_GROUPS = {"Internal Master Category"}` — a deliberately narrow filter.

### `spending_summary` filter_category handles split transactions correctly

**What was wrong:** `filter_category` ran as a pre-filter at the parent level, matching against `category_name`. Split transactions have `category_name == "Split"` on the parent, so any split was dropped wholesale even when one of its subtransactions matched the filter. Real-world impact: Costco, Target, etc. splits with a grocery component were invisible to `filter_category="Groceries"` queries — John's Feb 2026 grocery total came back $693 when it should have been $970 (the $277 Costco split was missing).

**Original decision (wrong):** Documented as a known limitation ("use search_transactions or export_transactions for split-scoped category analysis"). Defensible in the spec, wrong in practice — YNAB's whole point is categorizing mixed-basket purchases via splits, so `filter_category` without split awareness misses the most common case.

**Fix:** Moved `filter_category` from a pre-filter into the attribution stage. `_attribute_children` now iterates subtransactions and emits one unit per matching sub (under category/payee grouping). `_attribute_parent` (month grouping) sums matching subs into a single unit so the per-transaction count stays 1 regardless of filter state. `filter_payee` stays at the parent level because subtransactions inherit the parent's payee by spec.

**Why tests missed it the first time:** The split-handling tests in `test_tools_forensics.py` exercised splits WITHOUT `filter_category`, and the filter tests exercised non-splits. No combined-case test covered the actual failure path. Added two new tests (`test_spending_summary_filter_category_includes_matching_split_subs`, `test_spending_summary_filter_category_group_by_month_with_splits`).

**Lesson (reinforcing the earlier income-detection one):** smoke testing against a real budget surfaced what no unit-test combination did. Good unit tests cover the API contract; they can't cover cases you didn't think to write. Keep smoke-testing with real data at each milestone.

## Implementation gotchas worth recording

### FastMCP `@mcp.tool(name="...")` works in v2.13.3

The FastMCP documentation wasn't explicit about whether the `name=` kwarg was supported. It is. Used in `server.py` to expose clean tool names (`list_budgets`, not `_list_budgets`) while keeping the internal function names underscore-prefixed to avoid collision with the imported business-logic functions of the same name.

### `pytest-asyncio` with `asyncio_mode = "auto"` required for docstring test

`tests/test_docstrings.py` uses FastMCP's async `Client(mcp)` to introspect registered tools. Without `asyncio_mode = "auto"` in `pyproject.toml`, every async test would need an explicit `@pytest.mark.asyncio` decorator (and was originally written that way). The `"auto"` mode is cleaner and doesn't require decorators.

### Python 3.14 is in use

The test suite was built and run against Python 3.14 in this session. The `pyproject.toml` floor is `>=3.10`, so the code uses modern syntax (`str | None`, `dict[str, Any]`). If you ever run on an older interpreter, those would need to become `Optional[str]` / `Dict[str, Any]`.

### `dateutil.relativedelta` is a dependency specifically for `+months`

Standard library `datetime.timedelta` doesn't support month-granularity arithmetic because months have variable length. `python-dateutil`'s `relativedelta(months=N)` clamps to the last valid day (Jan 31 + 1mo = Feb 28/29) which is what we want for scheduled-transaction expansion.

### Docstring consistency test catches real drift

When first run, `test_docstrings.py` flagged 22 parameter-mention gaps across 10 of the 11 tools — each `@mcp.tool` function's docstring was missing one or more parameter names. All fixed in one pass. This would be an ongoing maintenance hazard without the automated check; the LLM-facing descriptions would otherwise drift silently from the schema on refactors.

## Workflow notes (for future multi-task builds)

This project was built via the subagent-driven-development skill: brainstorm → writing-plans → subagent-driven-development. 25 tasks, 138 tests, ~2 hours wall-clock, ~40 subagent dispatches (implementer + spec reviewer + code-quality reviewer per task, plus three fix-loop mini-dispatches and one final holistic review).

### What worked

- **Fresh subagent per task, with the full task text in the prompt.** No context pollution across tasks. Each subagent focuses on one small surface.
- **Two-stage review (spec, then quality) caught real bugs**: TTL cache staleness, plan-spec contradiction between monthly and `twiceAMonth` tests, minor docstring issues. Without both, each would have shipped silently.
- **Haiku for mechanical tasks, Sonnet for logic tasks** was a cost/quality win. The scaffolding and review tasks ran fine on Haiku.
- **Docstring-vs-schema consistency test** is a tiny cost (~30 lines) with outsized value for LLM-facing code.

### What tripped us up

- **Write tool doesn't default to CRLF on Windows.** Had to run `unix2dos` after every file write and verify with `file`. Became routine but added friction to every task.
- **Plan's literal test code had two bugs** that slipped through the spec review: a trailing-comma in one test that silently broke it (turned `client` into a 1-tuple), and the contradictory monthly/`twiceAMonth` test expectations. TDD caught the second; a more careful plan review would have caught the first.
- **First implementer run on Task 11 reported CRLF correctly but shipped LF** — the self-report was wrong. The spec reviewer caught it. Lesson: trust-but-verify `file` output, don't accept implementer self-reports on CRLF.
