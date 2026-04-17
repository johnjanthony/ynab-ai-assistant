# YNAB AI Assistant — Monorepo

Personal YNAB tooling: a Python MCP server for AI agents, a Java HTTP server for browser-based chat, and a Chrome extension that injects an AI chat panel into `app.ynab.com`.

## Repository Layout

```
YNAB/
  MCP/            Python MCP server (FastMCP, 11 read-only YNAB tools)
                  Used by Gemini CLI and Claude Code via stdio transport
  HTTP-Server/    Java Spring Boot server (in progress)
                  Serves MCP (stdio) + REST chat endpoint for the extension
  extension/      Chrome MV3 extension (in progress)
                  Injects AI chat panel into app.ynab.com
  docs/           Monorepo-level documentation
  exports/        Transaction exports written by both servers (gitignored)
```

## Status

| Component | Status |
|---|---|
| `MCP/` Python server | ✅ Complete — 11 tools, smoke-tested |
| `HTTP-Server/` Java server | 🔲 Phase 1–5 — see `docs/ynab_ai_assistant_plan.md` |
| `extension/` Chrome extension | 🔲 Phase 6 — depends on HTTP-Server |

## Implementation Plan

See [`docs/ynab_ai_assistant_plan.md`](docs/ynab_ai_assistant_plan.md) for the full build plan, architecture, technology decisions, and phase-by-phase deliverables.

## Quick Start (MCP server — current)

See [`MCP/README.md`](MCP/README.md) for setup and client configuration.

## Environment Variables

All set at Windows user level (`[Environment]::SetEnvironmentVariable(..., "User")`):

| Variable | Required | Purpose |
|---|---|---|
| `YNAB_PERSONAL_TOKEN` | ✅ | YNAB Personal Access Token |
| `YNAB_DEFAULT_BUDGET_ID` | ✅ | Default budget UUID or `last-used` |
| `GEMINI_API_KEY` | ✅ | Gemini API key (for HTTP-Server chat endpoint) |
| `YNAB_EXPORT_DIR` | ✅ | Export directory — set to `C:/Work/YNAB/exports` |
| `YNAB_REQUEST_TIMEOUT` | optional | HTTP timeout in seconds (default 30) |
| `YNAB_CACHE_TTL` | optional | Cache TTL in seconds (default 300) |
