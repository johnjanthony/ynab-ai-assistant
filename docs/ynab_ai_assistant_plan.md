# YNAB AI Assistant — Implementation Plan

> **📜 HISTORICAL DOCUMENT**
>
> This is the **original implementation plan**, preserved for archaeological reference. It captures the design thinking and phased build sequence that produced the current system, but details have **drifted from reality** since — Phase 8 ("Unified MCP-over-SSE") is marked *Planned* here but was completed in commit `b00e5c0`; file-tree references to a `chat/` package reflect an earlier layout (the current layout uses `controller/` and `model/`); the sample `application.properties` shows the now-retired `gemini-2.0-flash`.
>
> For **current** documentation, see:
>
> - [README.md](../README.md) — setup, configuration, tool list
> - [docs/testing-gaps.md](testing-gaps.md) — automated test coverage and known gaps
> - The source code — the test suite (172 tests) is the authoritative behavioural spec

## Goal
Replace the Python MCP server with a Java Spring Boot application that:
1. Keeps the **Gemini CLI** working (MCP over stdio, no user-visible change)
2. Adds a **Chrome extension** chat panel injected into `app.ynab.com`
3. Runs as a proper **Windows Service** (auto-start, auto-restart)

---

## Architecture Overview

```
┌──────────────────────────────────┐     ┌─────────────────────────┐
│  Gemini CLI                      │     │  Chrome Browser         │
│  (settings.json → java -jar ...) │     │  (app.ynab.com)         │
└────────────┬─────────────────────┘     └────────────┬────────────┘
             │ MCP / stdio                             │ fetch (localhost)
             ▼                                         ▼
┌────────────────────────────────────────────────────────────────────┐
│            ynab-ai-server  (Spring Boot 3.5 / Java 25)             │
│                                                                    │
│  MCP Server (stdio)          REST Chat Endpoint                    │
│  spring-ai-starter-mcp-server  POST /api/chat                      │
│                                                                    │
│  11 @Tool methods  ←────────────────────────────────────────────── │
│  (same logic as Python, now Java)    ↑                             │
│                                      │ Gemini API (function call   │
│  YnabClient (HTTP → api.ynab.com) ───┘ loop, driven by server)    │
└────────────────────────────────────────────────────────────────────┘
             │
             ▼
    Windows Service (WinSW)
    auto-start on login, auto-restart on crash
```

> **Important distinction:** For the CLI, Spring Boot acts as an MCP *server* (provides tools, Gemini CLI drives the AI). For the extension, Spring Boot acts as an AI *orchestrator* (drives Gemini itself, executes tools, returns plain text).

---

## Technology Stack

| Concern | Choice | Rationale |
|---|---|---|
| Framework | Spring Boot 3.5.x | Java 25 compatible, ecosystem |
| AI / MCP | Spring AI 1.0 GA | First-class Gemini + MCP support |
| MCP transport (CLI) | `stdio` | No change to Gemini CLI config |
| Chat transport (extension) | HTTP REST | Simple, CORS-friendly |
| Windows Service | WinSW 3.x | Single XML config, auto-restart |
| Build | Maven | Familiar, fat-jar packaging |
| Extension | Chrome MV3 | Content script + service worker |

---

## Repository Layout

```
C:\Work\YNAB\                         ← monorepo root (renamed from YNAB_mcp)
  MCP\                                ← Python MCP server (moved here)
    server.py
    config.py  ynab_client.py  ...
    README.md
  HTTP-Server\                        ← new Java Spring Boot server
    pom.xml
    winsw\
      ynab-ai-server.xml              ← Windows Service descriptor
    src\main\java\com\johnanthony\ynab\
      YnabAiServerApplication.java
      config\
        AppConfig.java                ← beans: YnabClient, ChatClient
        WebConfig.java                ← CORS for chrome-extension://
      client\
        YnabClient.java               ← YNAB API v1 (RestClient)
        YnabModels.java               ← POJOs for API responses
      tools\
        BudgetTools.java              ← list_budgets, list_accounts, list_categories
        ForensicsTools.java           ← find_last_transactions, search_transactions,
                                         spending_summary, get_month_budget
        ForecastTools.java            ← list_scheduled_transactions,
                                         project_account_balance
        ExportTools.java              ← export_transactions
        CacheTools.java               ← refresh_budget_cache
      chat\
        ChatController.java           ← POST /api/chat
        ChatRequest.java              ← { message, context }
        ChatResponse.java             ← { reply }
    src\main\resources\
      application.properties
  extension\                          ← Chrome extension
    manifest.json
    content.js                        ← injected into app.ynab.com
    panel.html / panel.css
    background.js                     ← service worker (fetch to localhost)
    options.html / options.js
    icons\
      icon16.png  icon48.png  icon128.png
```

---

## Phase 1 — Java Server: Foundation ✅
## Phase 2 — Java Server: Tools ✅
## Phase 3 — MCP Server (Gemini CLI) ✅
## Phase 4 — Chat REST Endpoint (for Extension) ✅
## Phase 5 — Windows Service (WinSW) ✅
## Phase 6 — Chrome Extension ✅

---

## Phase 7 — Migration & Cleanup (In Progress)

1. Confirm Gemini CLI works via Java server (Phase 3 complete) ✅
2. Confirm extension works end-to-end (Phase 6 complete) ✅
3. Remove `C:\Work\YNAB\MCP\start_server.cmd` (Superseded, but kept for user reference)
4. Update `settings.json` to point to Java jar
5. `GEMINI_API_KEY` already set at system level ✅
6. Root `README.md` already updated ✅

---

## Phase 8 — Unified MCP-over-SSE (Planned)

1. Add `spring-ai-mcp-server-webmvc` dependency
2. Enable MCP SSE transport in the `http` profile
3. Unify CLI and Extension to talk to the same running Windows Service
4. This eliminates JVM startup latency for CLI tools and shares caching between browser and terminal.

---

## Build Sequence Summary

| Phase | Effort | Status |
|---|---|---|
| 1 — Foundation (Maven + YnabClient) | ~2h | **Complete** |
| 2 — 11 Tools ported to Java | ~3h | **Complete** |
| 3 — MCP / CLI validation | ~30m | **Complete** |
| 4 — Chat REST endpoint | ~1h | **Complete** |
| 5 — WinSW Windows Service | ~30m | **Complete** |
| 6 — Chrome Extension | ~3h | **Complete** |
| 7 — Migration cleanup | ~30m | **Complete** |
| 8 — MCP-over-SSE bridge for CLI | ~2h | *Pending* |

**Total estimate: ~12-13 hours of focused implementation.**

### 1.1 Maven project setup
- `spring-boot-starter-web`
- `spring-ai-starter-mcp-server` (for CLI compat)
- `spring-ai-starter-model-google-gemini` (for extension chat)
- Java 25, fat-jar packaging

> [!NOTE]
> Verify exact Spring AI artifact IDs at [start.spring.io](https://start.spring.io) before writing `pom.xml` — they shift between milestone releases. Look for **MCP Server** and **Google Gemini** starters.

### 1.2 `application.properties` (key entries)
```properties
# YNAB
ynab.personal-token=${YNAB_PERSONAL_TOKEN}
ynab.default-budget-id=${YNAB_DEFAULT_BUDGET_ID}
ynab.base-url=https://api.ynab.com/v1
ynab.cache-ttl-seconds=300
ynab.export-dir=${YNAB_EXPORT_DIR:C:/Work/YNAB/exports}

# Gemini
spring.ai.google.genai.api-key=${GEMINI_API_KEY}
spring.ai.google.genai.chat.model=gemini-2.0-flash

# MCP (stdio mode for CLI)
spring.ai.mcp.server.enabled=true
spring.ai.mcp.server.stdio=true
spring.main.web-application-type=none   ← stdio profile only
spring.main.banner-mode=off
logging.pattern.console=               ← must be silent for stdio

# Server port (HTTP profile for extension)
server.port=8765
```

> [!IMPORTANT]
> `ynab.export-dir` uses `${YNAB_EXPORT_DIR:C:/Work/YNAB/exports}` — Spring's colon-default syntax. The absolute fallback ensures exports always land in the same place regardless of the service's working directory. Do NOT use `./exports` (relative paths are unpredictable for Windows Services). `YNAB_EXPORT_DIR` is set at user level; `C:\Work\YNAB\exports\` is gitignored at the repo root.

> [!NOTE]
> `GEMINI_API_KEY` is set as a Windows user-level environment variable (confirmed).

> **Two Spring profiles:** `stdio` (for CLI via MCP) and `http` (for extension). WinSW runs the `http` profile. Gemini CLI can still launch a separate stdio instance on demand, or we configure the CLI to also use HTTP.

### 1.3 `YnabClient.java`
Port the Python `YnabClient` to Java using Spring's `RestClient`. Preserve:
- Bearer token auth header
- Per-budget caching (ConcurrentHashMap with TTL)
- Rate-limit retry (429 → exponential backoff)
- All endpoint methods used by the 11 tools

---

## Phase 2 — Java Server: Tools

**Deliverables:** All 11 tools as Spring AI `@Tool` methods, passing unit tests.

Each tool class is annotated `@Component`. Methods are annotated `@Tool(description = "...")` matching the existing Python docstrings exactly (the CLI relies on these descriptions for tool selection).

### Tools mapping
| Python function | Java class | Method |
|---|---|---|
| `list_budgets` | `BudgetTools` | `listBudgets()` |
| `list_accounts` | `BudgetTools` | `listAccounts(budgetId, includeClosed)` |
| `list_categories` | `BudgetTools` | `listCategories(budgetId)` |
| `find_last_transactions` | `ForensicsTools` | `findLastTransactions(query, budgetId, limit)` |
| `search_transactions` | `ForensicsTools` | `searchTransactions(...)` |
| `spending_summary` | `ForensicsTools` | `spendingSummary(...)` |
| `get_month_budget` | `ForensicsTools` | `getMonthBudget(month, budgetId)` |
| `list_scheduled_transactions` | `ForecastTools` | `listScheduledTransactions(budgetId, daysAhead)` |
| `project_account_balance` | `ForecastTools` | `projectAccountBalance(throughDate, budgetId, account)` |
| `export_transactions` | `ExportTools` | `exportTransactions(...)` |
| `refresh_budget_cache` | `CacheTools` | `refreshBudgetCache(budgetId)` |

---

## Phase 3 — MCP Server (Gemini CLI)

**Deliverables:** Gemini CLI works exactly as today, but backed by the Java server.

### 3.1 Stdio profile
When launched with `-Dspring.profiles.active=stdio`, the app:
- Disables the HTTP server (`web-application-type=none`)
- Silences all console output (required for stdio MCP)
- Registers all 11 tools with the MCP server

### 3.2 Update `settings.json`
```json
"ynab": {
  "command": "java",
  "args": [
    "-Dspring.profiles.active=stdio",
    "-jar", "C:/Work/YNAB/HTTP-Server/target/ynab-ai-server.jar"
  ],
  "trust": true
}
```
Remove `C:\Work\YNAB\MCP\start_server.cmd` — env vars are at user level and Java inherits them.

> [!NOTE]
> **Future migration (post-MVP):** Migrate Gemini CLI from launching a fresh stdio instance to connecting to the always-on HTTP service via **MCP-over-SSE bridge**. This eliminates the JVM cold-start on every CLI session and unifies the single running process. Tracked as a follow-up after the extension is stable.

### 3.3 Validation
Run `/mcp reload` in Gemini CLI, confirm all 11 tools appear and a query returns a correct answer.

---

## Phase 4 — Chat REST Endpoint (for Extension)

**Deliverables:** `POST http://localhost:8765/api/chat` works end-to-end.

### Request / Response
```json
// Request
{
  "message": "How much did I spend on groceries last month?",
  "context": {
    "budgetId": "4352d038-...",   // parsed from current YNAB URL
    "currentPage": "accounts"     // hint for the model
  }
}

// Response
{
  "reply": "You spent $312.47 on groceries in March across 14 transactions..."
}
```

### `ChatController.java`
- `@CrossOrigin` scoped to `chrome-extension://*`
- Delegates to `ChatService`

### `ChatService.java`
Drives the Gemini agentic loop:
1. Build system prompt (YNAB assistant persona from `SKILL.md`)
2. Add user message + page context
3. Send to Gemini with all 11 tools registered
4. If Gemini returns a tool call → execute → feed result back
5. Repeat until Gemini returns a text response
6. Return text to controller

### CORS
`WebConfig.java` allows `chrome-extension://*` origin on `/api/**`.

---

## Phase 5 — Windows Service (WinSW)

**Deliverables:** Server auto-starts on login as a Windows Service, no terminal window.

### `winsw\ynab-ai-server.xml`
```xml
<service>
  <id>ynab-ai-server</id>
  <name>YNAB AI Server</name>
  <description>YNAB AI assistant backend — MCP + chat REST endpoint</description>
  <executable>java</executable>
  <arguments>-Dspring.profiles.active=http -jar "C:\Work\YNAB\HTTP-Server\target\ynab-ai-server.jar"</arguments>
  <env name="YNAB_PERSONAL_TOKEN" value="%YNAB_PERSONAL_TOKEN%"/>
  <env name="YNAB_DEFAULT_BUDGET_ID" value="%YNAB_DEFAULT_BUDGET_ID%"/>
  <env name="GEMINI_API_KEY" value="%GEMINI_API_KEY%"/>
  <env name="YNAB_EXPORT_DIR" value="%YNAB_EXPORT_DIR%"/>
  <logmode>rotate</logmode>
  <startmode>Automatic</startmode>
  <onfailure action="restart" delay="10 sec"/>
  <onfailure action="restart" delay="20 sec"/>
  <onfailure action="none"/>
</service>
```

### Installation (one-time, run as admin)
```powershell
.\winsw\ynab-ai-server.exe install
.\winsw\ynab-ai-server.exe start
```

---

## Phase 6 — Chrome Extension

**Deliverables:** Floating chat panel in `app.ynab.com`, talking to localhost.

### `manifest.json` (MV3 highlights)
```json
{
  "manifest_version": 3,
  "name": "YNAB AI Assistant",
  "version": "1.0",
  "permissions": ["storage"],
  "host_permissions": ["https://app.ynab.com/*", "http://localhost:8765/*"],
  "content_scripts": [{
    "matches": ["https://app.ynab.com/*"],
    "js": ["content.js"],
    "css": ["panel.css"]
  }],
  "background": { "service_worker": "background.js" },
  "options_ui": { "page": "options.html" }
}
```

### `content.js` — what it does
1. Injects a floating panel button into the YNAB nav bar
2. On open: renders the chat panel (iframe-free, direct DOM injection)
3. Extracts context from the current URL:
   - Budget ID: `app.ynab.com/[uuid]/...`
   - Current page: accounts / budget / reports
4. Sends messages to `background.js` via `chrome.runtime.sendMessage`

### `background.js` — what it does
1. Receives `{ message, context }` from content script
2. POSTs to `http://localhost:8765/api/chat`
3. Returns response text to content script

### Panel UX
- Slide-in panel from the right edge (doesn't disrupt YNAB layout)
- Chat history persists per tab session (`sessionStorage`)
- "Thinking..." indicator while awaiting response
- Markdown rendering for formatted responses (amounts, tables)

### `options.html`
- Port number (default 8765)
- Model selection (future)

---

## Phase 7 — Migration & Cleanup

1. Confirm Gemini CLI works via Java server (Phase 3 complete)
2. Confirm extension works end-to-end (Phase 6 complete)
3. Remove `C:\Work\YNAB\MCP\start_server.cmd` (superseded)
4. Update `settings.json` to point to Java jar
5. `GEMINI_API_KEY` already set at user level ✅
6. Root `README.md` already updated ✅

---

## Build Sequence Summary

| Phase | Effort | Blocker |
|---|---|---|
| 1 — Foundation (Maven + YnabClient) | ~2h | None |
| 2 — 11 Tools ported to Java | ~3h | Phase 1 |
| 3 — MCP / CLI validation | ~30m | Phase 2 |
| 4 — Chat REST endpoint | ~1h | Phase 2 |
| 5 — WinSW Windows Service | ~30m | Phase 4 |
| 6 — Chrome Extension | ~3h | Phase 4 |
| 7 — Migration cleanup | ~30m | Phases 3+6 |
| *(Future)* MCP-over-SSE bridge for CLI | TBD | Phase 7 |

**Total estimate: ~10-11 hours of focused implementation.**

---

## Decisions Resolved

| # | Decision | Answer |
|---|---|---|
| 1 | Java project location | `C:\Work\YNAB\HTTP-Server\` |
| 2 | Gemini API key env var name | `GEMINI_API_KEY` ✅ set |
| 3 | Gemini CLI transport | stdio on-demand for now; MCP-over-SSE bridge planned as future phase |
| 4 | Python project fate | Stays in repo, moved to `C:\Work\YNAB\MCP\` |
| 5 | Export directory | `C:\Work\YNAB\exports\` shared by both servers; set via `YNAB_EXPORT_DIR` user env var; gitignored at repo root |
