# YNAB AI Assistant — Repo Guide

Guidance for Claude Code when working in `C:\Work\YNAB`. This is a personal (single-author) monorepo, not a team repo.

## What this is

Personal YNAB tooling in three parts:

| Path | What it is |
| --- | --- |
| `HTTP-Server/` | Java 25 / Spring Boot 3.5 server. **Primary component.** Exposes YNAB tools over MCP-SSE and a Gemini-backed chat REST endpoint. Runs as a Windows Service via WinSW. |
| `extension/` | Chrome MV3 extension, injects a chat panel into `app.ynab.com`. |
| `MCP/` | Legacy Python FastMCP server. Superseded by the Java one; reference only, do not extend. |

## Git

**This repo opts in to direct-to-main commits.** `main` is the only branch; committing straight to it is expected and does not require a feature branch. The Branch Check still applies in its other respects: run `git branch --show-current` fresh, and check `git status` for foreign changes before staging. Pushing still requires John's explicit direction.

## Build, test, run

```bash
cd HTTP-Server
mvn clean package            # build + run tests
mvn test                     # tests only
mvn test -Dtest=BudgetToolsTest
```

Rebuild and restart the running service (from the repo root, Windows shell):

```cmd
rebuild_and_restart.bat
```

That stops the WinSW service, runs `mvn clean package -DskipTests`, and starts it again. A code change is **not live for MCP clients until the service restarts** — the MCP client talks to the packaged jar, not your working tree.

## How Claude Code reaches this server

`~/.claude.json` registers the `ynab` MCP server as SSE at `http://127.0.0.1:8765/mcp/sse`. So the `mcp__ynab__*` tools are served by the **WinSW Windows Service**, not by a process that inherits your shell environment. Two consequences:

- Editing source changes nothing until you rebuild and restart the service.
- The service sees only **Machine-scope** environment variables (see below).

The SSE transport depends on `spring.ai.mcp.server.keep-alive-interval=30s` in `application-http.properties`. Without server pings, Claude Code drops an idle SSE stream after about 6 minutes and silently reconnects to a fresh session it never initializes. The MCP SDK holds every request on such a session, so tool calls then fail with "The operation timed out" after 60s, while the server logs nothing. If that symptom returns, check the pings first: a fresh session opened by hand will still answer instantly.

## Environment variables: scope matters

Required: `YNAB_PERSONAL_TOKEN`, `YNAB_DEFAULT_BUDGET_ID`, `GEMINI_API_KEY`. Optional: `YNAB_EXPORT_DIR`, and the card payment scheduler's `CARD_PAYMENTS_ENABLED`, `CARD_PAYMENTS_DRY_RUN`, `CARD_PAYMENTS_FUNDING_ACCOUNT`, `AGENTMAIL_API_KEY`, `CARD_PAYMENTS_ALERT_FROM`, `CARD_PAYMENTS_ALERT_TO` and `CARD_PAYMENTS_EMAIL_CHANGES`. The scheduler runs only in the `http` profile, and its non-secret settings may be literal values in the service XML rather than `%VAR%` placeholders.

`HTTP-Server/winsw/ynab-ai-server.xml` passes each through as a `%VAR%` placeholder. WinSW expands those against the **service account's** environment, which contains Machine-scope variables only — a User-scope variable is invisible there, and WinSW then leaves the literal string `%VAR%` in place rather than failing.

**So every one of these must be set at Machine (System) scope, not User scope.** A User-scope-only variable fails silently and confusingly: Spring receives the literal `%YNAB_EXPORT_DIR%`, `Path.of()` treats it as a relative path, and exports land in `HTTP-Server/winsw/%YNAB_EXPORT_DIR%/`. Check with:

```powershell
[Environment]::GetEnvironmentVariable('YNAB_EXPORT_DIR','Machine')
```

## Jackson: YNAB DTOs need explicit snake_case

`YnabModels` records map the YNAB API's snake_case JSON. The injected `ObjectMapper` is Spring Boot's shared bean using default camelCase naming, and it also serializes REST responses — **do not** give it a global snake_case strategy to fix a mapping problem; that would change the server's own API output.

Instead, **every record in `YnabModels` carries `@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)`**, envelope wrappers included. This is easy to get wrong because single-word envelopes (`budgets`, `accounts`, `transactions`, `month`) deserialize correctly without the annotation — camelCase and snake_case are identical for them. Multi-word ones (`category_groups`, `scheduled_transactions`) silently yield `null`, which the client then converts to an empty list, so a broken mapping looks like "the user has no categories" rather than an error. Add the annotation to any new record regardless of whether it appears to need it.

## Verifying against the live API

The MCP tools are one layer above the YNAB API, so when a tool returns something implausible, check the API directly before assuming the data is real:

```bash
curl -s -H "Authorization: Bearer $YNAB_PERSONAL_TOKEN" "https://api.ynab.com/v1/budgets/<budget-id>/categories" | python -m json.tool | head
```

A populated API response plus an empty tool response means a server bug, not an empty budget.

## Conventions

- Java source is **tab**-indented. Match it.
- Markdown files in this repo are CRLF in the working tree; `core.autocrlf=input` normalizes to LF on commit.
- `exports/` is gitignored.
