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
