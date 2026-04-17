# YNAB AI Assistant — Monorepo

Personal YNAB tooling: a robust Java Spring Boot server providing 11 financial tools, a Chrome extension for native AI chat within `app.ynab.com`, and a legacy Python MCP server for reference.

## Repository Layout

```
YNAB/
  HTTP-Server/    Java Spring Boot server (Primary)
                  Provides MCP (stdio/SSE) + REST chat endpoint for the extension
                  Runs as a background Windows Service
  extension/      Chrome MV3 extension
                  Injects sleek, resizable AI chat panel into app.ynab.com
  MCP/            Legacy Python MCP server (FastMCP)
                  Kept for reference or comparison
  docs/           Monorepo-level documentation
  exports/        Transaction exports written by both servers (gitignored)
```

## Status

| Component | Status |
|---|---|
| `HTTP-Server/` Java server | ✅ Complete — 11 tools + REST + Windows Service |
| `extension/` Chrome extension | ✅ Complete — Floating panel + Resizing + Dark Mode |
| `MCP/` Python server | ⚠️ Legacy — Superseded by Java implementation |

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
