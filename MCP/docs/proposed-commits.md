# Proposed Commits

The implementation plan called for one commit per task. Per John's instruction, the subagents did NOT commit; he's doing a single commit at the end. This file preserves the per-task commit messages that *would* have been made, in task order, in case you ever want to split the single commit back into 25 using `git reset`, `git add -p`, and these messages as a guide.

If you just do the single commit (likely), this file is a no-op reference.

## Build-phase (scaffolding + helpers)

```
chore: scaffold project with pyproject.toml, pytest config, env template
feat: add formatting.py with USD format_currency, parse_date, parse_month
feat: add frequency.py with all 13 YNAB frequencies and anchor-reset twiceAMonth
feat: add config.py with env loading, budget-id resolution, HTTP auth gating
feat: add YNABClient with Bearer auth and HTTP error translation
feat: add TTL cache with per-query keys and superset reuse for transactions
feat: add exponential-backoff retry on 429 and 5xx with Retry-After honor
```

## Tool-plumbing

```
feat: add tools._errors helpers for structured tool error envelopes
feat: add ToolContext and name-or-id resolver for account/category args
```

## Discovery tools

```
feat: add discovery tools (list_budgets, list_accounts, list_categories)
```

## Forensics tools

```
feat: add shared transaction row formatter
feat: add find_last_transactions with free-text match and 365d/3y lookback
feat: add spending_summary with net-by-category, splits, income exclusion, month grouping
feat: add get_month_budget with month parser and category filtering
feat: add search_transactions with endpoint routing and composable filters
```

## Forecasting tools

```
feat: add list_scheduled_transactions with occurrence expansion
feat: add project_account_balance with transfers and min/below-zero tracking
```

## Export + cache management

```
feat: add export_transactions writing CSV/JSON to YNAB_EXPORT_DIR
feat: add refresh_budget_cache tool
```

## Wiring + server

```
feat: re-export all 11 tools from tools package
feat: add server.py with FastMCP wiring, stdio/HTTP dispatch, and 11 tool registrations
```

## Skill, tests, docs

```
feat: add SKILL.md with persona and 7 behavioral rules
test: add docstring/schema consistency check for LLM-facing tool descriptions
test: add manual integration smoke test hitting real YNAB
docs: add README with setup for Claude Code, Desktop, Gemini CLI, Claude.ai
```

## Post-plan additions (not in the original 25)

Three things landed that weren't individual tasks but were done as fixes during the subagent-driven flow:

```
fix: anchor-to-original-day in _expand_fixed_months and _expand_twice_a_month to prevent drift across 31-day months
fix: superset-reuse cache entries inherit source timestamp to preserve TTL guarantee
fix: spending_summary uses parent payee for split subtransactions and adds (No Payee) bucket
docs: add Known Limitations section to README.md
docs: add docs/decisions.md capturing YAGNI cuts and gotchas
```

(These were folded into the relevant files during implementation rather than landing as separate commits.)

## Suggested single-commit message

If you do one commit for everything:

```
feat: initial implementation of YNAB MCP server

Read-only Model Context Protocol server exposing a personal YNAB budget to
AI agents, purpose-built for spending forensics and cash-flow forecasting.

Architecture:
- FastMCP with stdio (default) and HTTP/SSE transport modes
- Centralized YNABClient with Bearer auth, TTL cache (per-query keys +
  superset reuse with timestamp inheritance), and 3-try exponential backoff
- 11 MCP tools across discovery, forensics, forecasting, bulk export, and
  cache management
- Integer-first milliunit arithmetic throughout; hardcoded USD formatting
- Anchor-to-original-day scheduled-transaction frequency expansion (13
  YNAB frequencies, including community-observed twiceAMonth semantics)
- Net-by-category aggregation with split handling, income exclusion, and
  transfer exclusion

Tests: 138 passing (unit + docstring-vs-schema consistency). Manual smoke
test available at tests/smoke_test.py for validation against a real PAT.

Implemented via the superpowers:subagent-driven-development workflow from
the plan at docs/superpowers/plans/2026-04-16-ynab-mcp-forensics.md, which
was produced from the spec at
docs/superpowers/specs/2026-04-16-ynab-mcp-forensics-design.md. Design
decisions and known limitations captured in docs/decisions.md and the
README's "Known limitations" section respectively.
```
