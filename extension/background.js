// background.js

const API_BASE = 'http://localhost:8765';

chrome.runtime.onMessage.addListener((request, sender, sendResponse) => {
    if (request.action === "sendChat") {
        handleChatRequest(request.message, request.context, request.model)
            .then(reply => sendResponse({ success: true, reply }))
            .catch(error => sendResponse({ success: false, error: error.message }));
        return true; // async response
    }

    if (request.action === "fetchModels") {
        fetchModels()
            .then(data => sendResponse({ success: true, data }))
            .catch(error => sendResponse({ success: false, error: error.message }));
        return true; // async response
    }
});

async function handleChatRequest(message, context, model) {
    const body = { message, context };
    if (model) body.model = model;

    try {
        const response = await fetch(`${API_BASE}/api/chat`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(body)
        });

        if (!response.ok) {
            // The server returns RFC 7807 application/problem+json for typed errors
            // (quota exceeded, invalid API key, invalid model, etc). Prefer the
            // structured `detail` field; fall back to `title`; fall back to the raw body.
            const contentType = response.headers.get('Content-Type') || '';
            if (contentType.includes('application/problem+json') || contentType.includes('application/json')) {
                try {
                    const pd = await response.json();
                    const detail = pd.detail || pd.title || `HTTP ${response.status}`;
                    throw new Error(detail);
                } catch (parseErr) {
                    if (parseErr instanceof SyntaxError) {
                        throw new Error(`Server returned ${response.status}`);
                    }
                    throw parseErr;
                }
            }
            const errText = await response.text();
            throw new Error(`Server returned ${response.status}: ${errText}`);
        }

        const data = await response.json();
        return data.reply;
    } catch (error) {
        console.error("Chat API error:", error);
        throw error;
    }
}

async function fetchModels() {
    const response = await fetch(`${API_BASE}/api/models`, { method: 'GET' });
    if (!response.ok) {
        throw new Error(`Server returned ${response.status} on /api/models`);
    }
    return response.json(); // { models: [...], default: "..." }
}
