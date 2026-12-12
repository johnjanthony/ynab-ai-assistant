# YNAB AI Assistant — Monorepo

Personal YNAB tooling: a robust Java Spring Boot server providing 11 financial tools, a Chrome extension for native AI chat within `app.ynab.com`, and CLI integration for Claude Code and other MCP-compatible clients.

**Built with:** Java 25 · Spring Boot · Spring AI (Model Context Protocol) · Google GenAI (Gemini) · Chrome MV3 extension · Python (FastMCP, legacy server)

## Repository Layout

```text
YNAB/
  HTTP-Server/          Java Spring Boot server (Primary)
                        REST chat endpoint (for Chrome extension)
                        MCP-over-SSE endpoint (for Claude Code / MCP clients)
                        Runs as a background Windows Service (WinSW)
  extension/            Chrome MV3 extension
                        Injects AI chat panel into app.ynab.com
  MCP/                  Legacy Python MCP server (FastMCP)
                        Kept for reference — superseded by Java implementation
  docs/                 Monorepo-level documentation
  exports/              Transaction CSV/JSON exports (gitignored)
  rebuild_and_restart.bat  Convenience script: stop → build → start service
```

## Status

| Component | Status |
| --- | --- |
| `HTTP-Server/` Java server | ✅ Production — 11 tools, REST + MCP-SSE, Windows Service |
| `extension/` Chrome extension | ✅ Production — Floating panel, resizable, dark mode |
| `MCP/` Python server | ⚠️ Legacy — Superseded by Java implementation |

---

## How it Works (Dual Mode)

The Java server operates in two distinct modes depending on who initiates the conversation:

### 1. Browser Extension (Agentic Mode)

The **Java server acts as the AI brain**. It calls the Gemini API directly, manages its own tool-call loop, and returns a formatted answer to the extension.

- **Endpoint:** `POST http://localhost:8765/api/chat`
- **AI Model:** Configured in `HTTP-Server/src/main/resources/application.properties`
- **Quota:** Hits your **Gemini API** rate limits.

### 2. Claude Code / MCP Clients (Tool Mode)

The **CLI acts as the AI brain**. The Java server is a pure **data provider**, exposing the 11 YNAB tools via the MCP protocol for the client to call as it sees fit.

- **Endpoint:** `http://localhost:8765/mcp/sse`
- **Quota:** Hits the client's own model quota (e.g., Claude Sonnet). Does **not** consume your Gemini API key.

---

## Environment Variables

Set at **System level** (not User level) so the Windows Service can read them. After changing any variable, restart the service.

| Variable | Required | Purpose |
| --- | --- | --- |
| `YNAB_PERSONAL_TOKEN` | ✅ | YNAB Personal Access Token |
| `YNAB_DEFAULT_BUDGET_ID` | ✅ | Default budget UUID (or `last-used`) |
| `GEMINI_API_KEY` | ✅ | Gemini API key — used by the Chrome extension (Agentic Mode) |
| `YNAB_EXPORT_DIR` | optional | Export path (default: `C:/Work/YNAB/exports`) |
| `CARD_PAYMENTS_ENABLED` | optional | `true` turns on the credit card payment scheduler (off by default) |
| `CARD_PAYMENTS_DRY_RUN` | optional | Default `true`: the scheduler logs what it would do and writes nothing. `false` lets it write to YNAB |
| `CARD_PAYMENTS_BUDGETS` | optional | The budgets the scheduler works on, each with the account its card autopays come from: `<budget id>=<funding account name or ID>`, entries separated by `;` |
| `AGENTMAIL_API_KEY` | optional | AgentMail API key for the scheduler's emails |
| `CARD_PAYMENTS_ALERT_FROM` | optional | AgentMail inbox the scheduler's emails are sent from |
| `CARD_PAYMENTS_ALERT_TO` | optional | Address the scheduler's emails go to |
| `CARD_PAYMENTS_EMAIL_CHANGES` | optional | Default `false`: email only problems. `true` also emails every payment the scheduler creates, updates or deletes |

---

## Credit Card Payment Scheduler

Optional and off by default. Once a credit card's statement closes, the server records the expected autopay in YNAB as a one-time scheduled transfer from its budget's funding account, dated the due date - the same shape YNAB's "Record Payment" makes. The amount is the card's cleared balance as of the closing date, and it is kept in sync daily until the due date as late transactions clear. Problems are emailed; a successful run sends nothing.

It works on every budget listed in `CARD_PAYMENTS_BUDGETS`, for example `<budget id>=Personal Checking;<other budget id>=Joint Checking`, and on no other. `YNAB_DEFAULT_BUDGET_ID` does not affect it. Budgets are independent: a failure in one is reported and the others still run. Every line of its log and email starts with the budget's name.

A card takes part only when both of these hold:

- It is linked to its bank for automatic import. An unlinked card's cleared status moves only on a manual file import, so its balance on the closing date cannot be trusted.
- Its YNAB account note has a statement line, edited in the YNAB app:

  ```text
  statement: closes 22, due 16
  ```

  The numbers are days of the month, and a day past a month's end means its last day (`31` is month end). Other text in the note is fine. A card with no statement line is skipped silently, and a malformed one is emailed.

Choose the closing day whose YNAB cleared balance matches the statement, which can sit a day or two off the date printed on the statement.

The scheduler marks its own entries with a memo such as `auto: statement closed 2026-10-22 ($512.34)`, and changes only those, only while their amount still matches the memo and their date is still the due date. It never touches a payment you entered or edited. To stop it for one statement, set its entry's amount to $0. Deleting the entry is not enough, because the next run creates it again. To use your own payment instead, record yours and then delete the scheduler's entry; a run that sees both in between reports them as a likely duplicate.

It runs daily at 06:00 and about 30 seconds after the service starts, and only in the Windows Service (the `http` profile). Any other run of the server, including the `stdio` profile and tests, never starts it. Leave `CARD_PAYMENTS_DRY_RUN` at `true` first and check `HTTP-Server/logs/ynab-ai-server.out.log` for its `[dry run] would ...` lines before letting it write.

The non-secret settings (`CARD_PAYMENTS_ENABLED`, `CARD_PAYMENTS_DRY_RUN`, `CARD_PAYMENTS_EMAIL_CHANGES`, `CARD_PAYMENTS_BUDGETS` and the alert addresses) can be written as literal values in the service's WinSW XML instead of Machine-scope variables. Writing `CARD_PAYMENTS_ENABLED` and `CARD_PAYMENTS_DRY_RUN` as literals is safest: left as an unexpanded `%VAR%`, the first leaves the scheduler silently off and the second stops the service from starting.

At most one email goes out per run, listing everything that stopped a payment from being recorded: a YNAB API failure, a malformed statement line, a linked card whose bank connection needs attention in YNAB, a malformed `CARD_PAYMENTS_BUDGETS` entry or a budget the token cannot see, a funding account that cannot be found, a likely duplicate payment, or a setting left as an unexpanded `%VAR%` placeholder. With `CARD_PAYMENTS_EMAIL_CHANGES=true`, the same email also lists every payment the run created, updated or deleted, so any run that changed something sends one. A dry run changes nothing, so it only ever emails problems.

---

## Windows Service

The Java server runs as a background Windows Service managed by [WinSW](https://github.com/winsw/winsw).

### Managing the Service

```powershell
# From C:\Work\YNAB\HTTP-Server\
.\winsw\ynab-ai-server.exe start
.\winsw\ynab-ai-server.exe stop
.\winsw\ynab-ai-server.exe restart
```

### Rebuild & Restart (Convenience Script)

Run from `C:\Work\YNAB\`:

```bat
rebuild_and_restart.bat
```

This stops the service, rebuilds the Maven project, and restarts the service in one step.

> **Note:** If the build fails with a "file in use" error, run as **Administrator** to allow force-killing any orphaned `java.exe` processes.

### Logs

```text
HTTP-Server/logs/ynab-ai-server.out.log
HTTP-Server/logs/ynab-ai-server.err.log
```

---

## CLI Setup

### Claude Code

Register globally (available in all your projects):

```bash
claude mcp add ynab -s user --transport sse http://127.0.0.1:8765/mcp/sse
```

Or for the current project only (stored in `.mcp.json`):

```bash
claude mcp add ynab --transport sse http://127.0.0.1:8765/mcp/sse
```

Verify:

```bash
claude mcp list
```

### Other MCP Clients

Any MCP client that speaks SSE can connect to the same endpoint (`http://127.0.0.1:8765/mcp/sse`). Consult your client's documentation for how to register an SSE-transport MCP server.

---

## Chrome Extension Setup

1. Open Chrome and go to `chrome://extensions`
2. Enable **Developer Mode** (top right)
3. Click **"Load unpacked"** and select the `extension/` folder
4. Navigate to `https://app.ynab.com` — the AI chat button appears in the bottom-right corner

---

## Model Configuration

The Chrome extension has a model-selector dropdown in the chat panel header. Your selection is remembered for the tab session (closing the tab resets to the configured default).

Two properties in [HTTP-Server/src/main/resources/application.properties](HTTP-Server/src/main/resources/application.properties) control the model surface:

```properties
# Default when the extension sends no override (and the value Spring AI auto-configures):
spring.ai.google.genai.chat.options.model=gemini-2.5-flash

# Allow-list surfaced to the extension's dropdown via GET /api/models.
# The default is always selectable even if omitted here.
ynab.allowed-models=gemini-2.5-flash,gemini-2.5-pro,gemini-3.1-flash-lite-preview
```

To add or remove a model:

1. Edit `ynab.allowed-models` (comma-separated).
2. Run `rebuild_and_restart.bat` from the repo root.
3. Refresh the YNAB tab — the extension re-fetches `/api/models` on panel init.

Requests with an unknown model (e.g. a tampered extension or a typo in properties) fail fast with HTTP 400 + an RFC 7807 `ProblemDetail` body listing the allow-list as candidates, surfaced cleanly in the chat panel.

> **Note:** `gemini-2.0-flash` was retired in early 2026. Use `gemini-2.5-flash`, `gemini-2.5-pro`, or `gemini-3.1-flash-lite-preview`.

---

## 11 Financial Tools

Exposed to all clients (Chrome extension, Claude Code, and other MCP clients). Tool names match what Spring AI registers and what the MCP clients see over the wire — use these exact names when referencing tools in prompts or scripts.

| Tool | Description |
| --- | --- |
| `listBudgets` | List all YNAB budgets (id, name, last-modified, currency). Call once per session when `budget_id` is unknown. |
| `listAccounts` | List accounts for a budget with formatted balances; closed accounts hidden unless `include_closed=true`. |
| `listCategories` | Category groups with budgeted/activity/balance for the current month; each category has an `overdrawn` bool. |
| `findLastTransactions` | Most recent transactions whose payee/memo/category contains `query` (case-insensitive). Searches 365 days, widens to 3 years if empty. |
| `searchTransactions` | Structured transaction search: filter by `query`, `start_date`/`end_date`, `account`, `category`, `min_amount`/`max_amount` (magnitude), `cleared` (true = cleared/reconciled, false = uncleared), `approved` (true/false), `limit` (1–200). Each result row exposes `cleared` (boolean) + `cleared_status` (raw `"cleared"`/`"uncleared"`/`"reconciled"`) + `approved`. |
| `spendingSummary` | Aggregate spending over a date range. `group_by` = `category` \| `payee` \| `month`. Refunds net in category; income → `inflow_total`; transfers excluded. |
| `getMonthBudget` | Retrospective budget-vs-actual for a month. `month` accepts `YYYY-MM`, `YYYY-MM-01`, or `current`. |
| `listScheduledTransactions` | Upcoming scheduled transactions through today + `days_ahead` (1–365). Recurring frequencies expanded into individual occurrences. |
| `projectAccountBalance` | Project balance(s) forward by applying scheduled transactions through `through_date`. Reports per-account starting/ending/min balances and a `below_zero` flag. |
| `exportTransactions` | Write transactions to a CSV or JSON file on disk. Filters: `cleared` (true = cleared/reconciled only, false = uncleared only), `approved` (true/false). `expand_splits` unpacks subtransactions; `fields` projects columns. Default columns include `cleared` (bool) and `cleared_status` (raw 3-state). Returns metadata + first-row preview. |
| `refreshBudgetCache` | Drop the server-side cache for a budget so the next query refetches fresh. Use after web-app edits or when results look stale. |

> The list above is test-enforced. [`YnabAiServerApplicationTests.toolCallbackProviderExposesDocumentedNames`](HTTP-Server/src/test/java/com/johnanthony/ynab/YnabAiServerApplicationTests.java) asserts exactly these 11 names are registered — any rename or addition that skips this README will fail CI.

---

## Troubleshooting

### Model Not Found (404)

The model ID in `application.properties` may be retired. Check [Google AI Studio](https://aistudio.google.com/) for current model IDs.

### API Quota Exceeded (429)

- Ensure a **Billing Account** is linked to your Google Cloud project.
- New projects can take up to 24 hours for quota to propagate.
- The Gemini API key is **only** used by the Chrome extension — Claude Code and other MCP clients use their own quotas.

### Build Fails (File In Use)

A ghost `java.exe` process is holding the JAR. Run `rebuild_and_restart.bat` as **Administrator** to force-kill it, or manually kill `java.exe` in Task Manager and retry normally.

### Claude Code Can't Connect

- Ensure the Windows Service is running: `.\winsw\ynab-ai-server.exe start`
- Use `--transport sse` in the `claude mcp add` command (omitting this causes a Windows filename error)
- Try `127.0.0.1` instead of `localhost` to bypass local DNS quirks

---

## Further Reading

- **[docs/testing-gaps.md](docs/testing-gaps.md)** — what is and isn't covered by the automated test suite, and the remediation plan if the Gemini integration gap ever bites.
- **[docs/ynab_ai_assistant_plan.md](docs/ynab_ai_assistant_plan.md)** — original implementation plan (historical; details on phases and architecture decisions).
