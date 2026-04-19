# YNAB AI Assistant — Chrome Extension

A Manifest V3 extension that injects a floating AI chat panel into `app.ynab.com`. The panel talks to the always-on Windows Service at `localhost:8765` — see the monorepo [README.md](../README.md) for service setup and the 11-tool catalog this extension exposes.

## Files

| File | Role |
| --- | --- |
| [manifest.json](manifest.json) | MV3 manifest — declares permissions, content-script injection, service worker, and options UI |
| [content.js](content.js) | Injected into `app.ynab.com`. Owns the panel DOM, user-input handling, message rendering, resize/drag, history persistence |
| [panel.css](panel.css) | Panel styles (light + dark) — all scoped under a single shadow-root-like prefix to avoid clashing with YNAB's own CSS |
| [background.js](background.js) | Service worker. Only job: receive a `{message, context}` from `content.js`, POST it to `/api/chat`, relay the reply (or parse the RFC 7807 ProblemDetail error body) back |
| [options.html](options.html) / [options.js](options.js) | Extension options page — currently minimal (server port placeholder for future) |

## Message flow

```text
YNAB tab (content.js)
  │
  │  chrome.runtime.sendMessage({action: "sendChat", message, context})
  ▼
background.js (service worker)
  │
  │  POST http://localhost:8765/api/chat
  │  body: { message, context: { budgetId, currentPage } }
  ▼
HTTP-Server (Spring Boot, Windows Service)
  │
  │  200 OK → { reply: "..." }                         (happy path)
  │  4xx/5xx → application/problem+json ProblemDetail  (typed error)
  ▼
background.js parses the response:
  - response.ok           → return data.reply
  - Content-Type problem+json or application/json
                          → throw Error(pd.detail || pd.title)
  - other error           → throw Error(response.status + " " + body)
  ▼
content.js renders the reply (or the error message) in the panel
```

`context.budgetId` is extracted from the URL (`app.ynab.com/{uuid}/...`) and `context.currentPage` from the route (`accounts`, `budget`, `reports`, etc.). Both are passed to the Spring server's [ChatPromptParams](../HTTP-Server/src/main/java/com/johnanthony/ynab/service/ChatPromptParams.java), threaded into the system prompt as `{budgetId}` and `{currentPage}` placeholders.

## Developer setup

1. `chrome://extensions` → enable **Developer mode**.
2. **Load unpacked** → select the `extension/` folder.
3. Open `https://app.ynab.com` — a floating 💬 button should appear in the bottom-right corner.

After editing any file, click **Reload** on the extension card (or the 🔄 icon) and refresh the YNAB tab. Content scripts are not hot-reloaded.

## Debugging

- **Panel UI / user input** — DevTools on the YNAB tab, console shows `content.js` logs.
- **HTTP calls / errors** — the service worker has its own DevTools context: `chrome://extensions` → this extension → **Inspect views: service worker**.
- **Typed server errors** — when the Spring server returns a ProblemDetail, `background.js` surfaces `pd.detail` (or `pd.title`) as the thrown `Error.message`. So "AI API quota exceeded" etc. appear cleanly in the panel without JSON noise.

## Notes

- **No build step.** Source files are loaded as-is. Edit, reload, done.
- **No npm dependencies.** Deliberately vanilla — MV3 + plain DOM APIs. Anything fancier would need a build pipeline and this extension isn't large enough to justify it.
- **Chat history** persists per YNAB tab via `sessionStorage`. Closing the tab clears it; opening a new tab starts fresh.
- **CORS** — the Spring server's [WebConfig](../HTTP-Server/src/main/java/com/johnanthony/ynab/config/WebConfig.java) allows `chrome-extension://*` on `/api/**`. If you change the manifest ID or host permissions, update there too.
