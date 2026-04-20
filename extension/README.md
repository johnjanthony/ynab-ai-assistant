# YNAB AI Assistant — Chrome Extension

A Manifest V3 extension that injects a floating AI chat panel into `app.ynab.com`. The panel talks to the always-on Windows Service at `localhost:8765` — see the monorepo [README.md](../README.md) for service setup and the 11-tool catalog this extension exposes.

## Files

| File | Role |
| --- | --- |
| [manifest.json](manifest.json) | MV3 manifest — declares permissions, content-script injection, service worker, and options UI |
| [content.js](content.js) | Injected into `app.ynab.com`. Owns the panel DOM, user-input handling, message rendering, resize/drag, history persistence, **model-selector dropdown** (populated from the server's `/api/models`, selection persisted to `sessionStorage`), and a **capture-phase keyboard-shortcut suppressor on `window`** that stops YNAB's `?` → help-panel and other page-level shortcuts from firing while the user is typing in the chat |
| [panel.css](panel.css) | Panel styles (light + dark) — all scoped under a single shadow-root-like prefix to avoid clashing with YNAB's own CSS. Includes the model-selector bar styling |
| [background.js](background.js) | Service worker. Two actions: (a) `sendChat` — POSTs `{message, context, model?}` to `/api/chat`, relays the reply (or parses the RFC 7807 ProblemDetail error body) back. (b) `fetchModels` — GETs `/api/models` so `content.js` can populate the dropdown |
| [options.html](options.html) / [options.js](options.js) | Extension options page — currently minimal (server port placeholder for future) |

## Message flow

Two request types travel between the extension and the server. Both are mediated by `background.js` (content scripts can't call localhost HTTP directly under MV3's default CSP).

**Model list (panel init, once per page load):**

```text
content.js                                           background.js
  │  chrome.runtime.sendMessage({ action: "fetchModels" })
  ├──────────────────────────────────────────────────────►
  │                                                     │
  │                              GET /api/models        │
  │                              ├─────────────────────►  Spring
  │                              │◄─────────────────────
  │                              │  { models: [...], default: "..." }
  │◄──────────────────────────────────────────────────────
  │  response.data — populate dropdown; restore sessionStorage pick
```

**Chat message (per user submission):**

```text
content.js                                           background.js
  │  chrome.runtime.sendMessage({
  │    action: "sendChat",
  │    message, context: { budgetId, currentPage },
  │    model: <selected from dropdown, or null>
  │  })
  ├──────────────────────────────────────────────────────►
  │                                                     │
  │                              POST /api/chat          │
  │                              body: { message,        │
  │                                      context,        │
  │                                      model? }        │
  │                              ├─────────────────────►  Spring
  │                              │◄─────────────────────
  │                              │  200 OK { reply: "..." }       (happy)
  │                              │  4xx/5xx application/problem+json (typed error)
  │◄──────────────────────────────────────────────────────
  │  render reply (or pd.detail / pd.title as error)
```

`context.budgetId` is extracted from the URL (`app.ynab.com/{uuid}/...`) and `context.currentPage` from the route (`accounts`, `budget`, `reports`, etc.). Both are passed to the Spring server's [ChatPromptParams](../HTTP-Server/src/main/java/com/johnanthony/ynab/service/ChatPromptParams.java), threaded into the system prompt as `{budgetId}` and `{currentPage}` placeholders.

`model` is optional; when omitted the server uses its configured default. When present it's validated against [ModelRegistry](../HTTP-Server/src/main/java/com/johnanthony/ynab/service/ModelRegistry.java)'s allow-list (sourced from `ynab.allowed-models`), and unknown values fail with HTTP 400 ProblemDetail.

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
