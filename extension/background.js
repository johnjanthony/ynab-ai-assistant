// background.js

chrome.runtime.onMessage.addListener((request, sender, sendResponse) => {
    if (request.action === "sendChat") {
        handleChatRequest(request.message, request.context)
            .then(reply => sendResponse({ success: true, reply }))
            .catch(error => sendResponse({ success: false, error: error.message }));
        
        // Return true to indicate we will respond asynchronously
        return true; 
    }
});

async function handleChatRequest(message, context) {
    // In the future, we could pull the port from chrome.storage.sync 
    // configured via options.html. For now, hardcode to 8765.
    const apiUrl = 'http://localhost:8765/api/chat';

    try {
        const response = await fetch(apiUrl, {
            method: 'POST',
            headers: {
                'Content-Type': 'application/json'
            },
            body: JSON.stringify({
                message: message,
                context: context
            })
        });

        if (!response.ok) {
            // The server returns RFC 7807 application/problem+json for typed errors
            // (quota exceeded, invalid API key, etc). Prefer the structured `detail`
            // field; fall back to `title`; fall back to the raw body.
            const contentType = response.headers.get('Content-Type') || '';
            if (contentType.includes('application/problem+json') || contentType.includes('application/json')) {
                try {
                    const pd = await response.json();
                    const message = pd.detail || pd.title || `HTTP ${response.status}`;
                    throw new Error(message);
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
