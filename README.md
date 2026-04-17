# YNAB AI Assistant — Monorepo

Personal YNAB tooling: a robust Java Spring Boot server providing 11 financial tools, a Chrome extension for native AI chat within `app.ynab.com`, and CLI integration for Claude Code and Gemini CLI.

## Repository Layout

```
YNAB/
  HTTP-Server/          Java Spring Boot server (Primary)
                        REST chat endpoint (for Chrome extension)
                        MCP-over-SSE endpoint (for Claude Code / Gemini CLI)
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
|---|---|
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

### 2. Claude Code / Gemini CLI (Tool Mode)

The **CLI acts as the AI brain**. The Java server is a pure **data provider**, exposing the 11 YNAB tools via the MCP protocol for the CLI to call as it sees fit.

- **Endpoint:** `http://localhost:8765/mcp/sse`
- **Quota:** Hits the CLI's own model quota (e.g., Claude Sonnet, Gemini 2.5). Does **not** consume your Gemini API key.

---

## Environment Variables

Set at **System level** (not User level) so the Windows Service can read them. After changing any variable, restart the service.

| Variable | Required | Purpose |
|---|---|---|
| `YNAB_PERSONAL_TOKEN` | ✅ | YNAB Personal Access Token |
| `YNAB_DEFAULT_BUDGET_ID` | ✅ | Default budget UUID (or `last-used`) |
| `GEMINI_API_KEY` | ✅ | Gemini API key — used by the Chrome extension (Agentic Mode) |
| `YNAB_EXPORT_DIR` | optional | Export path (default: `C:/Work/YNAB/exports`) |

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

```
rebuild_and_restart.bat
```

This stops the service, rebuilds the Maven project, and restarts the service in one step.
> **Note:** If the build fails with a "file in use" error, run as **Administrator** to allow force-killing any orphaned `java.exe` processes.

### Logs

```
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

### Gemini CLI

Add via command (project-level by default):
```bash
gemini mcp add --transport sse ynab http://127.0.0.1:8765/mcp/sse
```

Or add manually to `~/.gemini/settings.json` for global access:
```json
{
  "mcpServers": {
    "ynab": {
      "url": "http://127.0.0.1:8765/mcp/sse"
    }
  }
}
```

Verify inside Gemini CLI:
```
/mcp list
```

---

## Chrome Extension Setup

1. Open Chrome and go to `chrome://extensions`
2. Enable **Developer Mode** (top right)
3. Click **"Load unpacked"** and select the `extension/` folder
4. Navigate to `https://app.ynab.com` — the AI chat button appears in the bottom-right corner

---

## Model Configuration

The Gemini model used by the Chrome extension is set in:

```
HTTP-Server/src/main/resources/application.properties
```

```properties
spring.ai.google.genai.chat.options.model=gemini-2.5-flash
```

> **Note:** As of April 2026, `gemini-2.0-flash` has been retired. Use `gemini-2.5-flash` or `gemini-3.1-flash-lite-preview`.

---

## 11 Financial Tools

Exposed to all clients (Chrome extension, Claude Code, Gemini CLI):

| Tool | Description |
|---|---|
| `get_budgets` | List all available YNAB budgets |
| `get_budget_summary` | High-level balance and overview |
| `get_category_groups` | Spending categories and available balances |
| `get_transactions` | Search/list transactions with filters |
| `get_accounts` | Bank and credit card accounts |
| `get_payees` | Frequently used payees |
| `get_scheduled_transactions` | Upcoming bills and recurring payments |
| `get_monthly_budget` | Budget details for a specific month |
| `export_transactions` | Export data to CSV/JSON |
| `analyze_spending` | Trends and outlier reports |
| `forecast_balance` | Predict future balances from historical data |

---

## Troubleshooting

### Model Not Found (404)
The model ID in `application.properties` may be retired. Check [Google AI Studio](https://aistudio.google.com/) for current model IDs.

### API Quota Exceeded (429)
- Ensure a **Billing Account** is linked to your Google Cloud project.
- New projects can take up to 24 hours for quota to propagate.
- The Gemini API key is **only** used by the Chrome extension — Claude Code and Gemini CLI use their own quotas.

### Build Fails (File In Use)
A ghost `java.exe` process is holding the JAR. Run `rebuild_and_restart.bat` as **Administrator** to force-kill it, or manually kill `java.exe` in Task Manager and retry normally.

### Claude Code Can't Connect
- Ensure the Windows Service is running: `.\winsw\ynab-ai-server.exe start`
- Use `--transport sse` in the `claude mcp add` command (omitting this causes a Windows filename error)
- Try `127.0.0.1` instead of `localhost` to bypass local DNS quirks
