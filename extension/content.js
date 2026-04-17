// content.js

// 1. Inject the Floating Action Button (FAB) and Panel
function injectUI() {
    if (document.getElementById('ynab-ai-fab')) return;

    // Create FAB
    const fab = document.createElement('div');
    fab.id = 'ynab-ai-fab';
    fab.innerHTML = `
        <svg viewBox="0 0 24 24" xmlns="http://www.w3.org/2000/svg">
            <path d="M12 2C6.48 2 2 5.92 2 10.75c0 2.65 1.34 5.01 3.46 6.55V22l3.43-1.89c.98.27 2.02.44 3.11.44 5.52 0 10-3.92 10-8.75S17.52 2 12 2zm0 16c-1 0-1.95-.15-2.85-.4l-2.07 1.14v-2.09A8.47 8.47 0 014 10.75C4 7.02 7.58 4 12 4s8 3.02 8 6.75-3.58 7.25-8 7.25z"/>
            <circle cx="8" cy="11" r="1.5"/>
            <circle cx="12" cy="11" r="1.5"/>
            <circle cx="16" cy="11" r="1.5"/>
        </svg>
    `;
    document.body.appendChild(fab);

    // Create Panel
    const panel = document.createElement('div');
    panel.id = 'ynab-ai-panel';
    panel.innerHTML = `
        <div id="ynab-ai-header">
            <h2><div class="status-dot"></div> YNAB AI Assistant</h2>
            <button id="ynab-ai-close">
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><line x1="18" y1="6" x2="6" y2="18"></line><line x1="6" y1="6" x2="18" y2="18"></line></svg>
            </button>
        </div>
        <div id="ynab-ai-messages">
            <div class="ai-message bot">Hello! I'm your YNAB AI assistant. How can I help you with your budget today?</div>
        </div>
        <div id="ynab-ai-input-area">
            <input type="text" id="ynab-ai-input" placeholder="Ask about your spending, budget, or transactions..." autocomplete="off"/>
            <button id="ynab-ai-send">
                <svg viewBox="0 0 24 24"><path d="M2.01 21L23 12 2.01 3 2 10l15 2-15 2z"/></svg>
            </button>
        </div>
        <div id="ynab-ai-resizer"></div>
    `;
    document.body.appendChild(panel);

    // Bind events
    fab.addEventListener('click', togglePanel);
    document.getElementById('ynab-ai-close').addEventListener('click', togglePanel);
    
    // Resize Logic
    const resizer = document.getElementById('ynab-ai-resizer');
    let isResizing = false;

    resizer.addEventListener('mousedown', (e) => {
        isResizing = true;
        resizer.classList.add('is-resizing');
        document.addEventListener('mousemove', handleMouseMove);
        document.addEventListener('mouseup', stopResizing);
        e.preventDefault();
    });

    function handleMouseMove(e) {
        if (!isResizing) return;
        const newWidth = window.innerWidth - e.clientX;
        if (newWidth > 320 && newWidth < window.innerWidth * 0.8) {
            panel.style.width = `${newWidth}px`;
        }
    }

    function stopResizing() {
        isResizing = false;
        resizer.classList.remove('is-resizing');
        document.removeEventListener('mousemove', handleMouseMove);
        document.removeEventListener('mouseup', stopResizing);
        savePanelWidth(panel.style.width);
    }
    
    const input = document.getElementById('ynab-ai-input');
    const sendBtn = document.getElementById('ynab-ai-send');

    input.addEventListener('keypress', (e) => {
        if (e.key === 'Enter') handleSend();
    });

    input.addEventListener('keydown', (e) => {
        if (e.key === 'Escape') {
            if (input.value) {
                input.value = '';
            } else {
                togglePanel();
            }
        }
    });

    sendBtn.addEventListener('click', handleSend);

    restoreChatHistory();
    restorePanelWidth();
}

function togglePanel() {
    const panel = document.getElementById('ynab-ai-panel');
    const fab = document.getElementById('ynab-ai-fab');
    panel.classList.toggle('ai-panel-open');
    const isOpen = panel.classList.contains('ai-panel-open');
    
    if (isOpen) {
        fab.classList.add('fab-hidden');
        document.getElementById('ynab-ai-input').focus();
    } else {
        fab.classList.remove('fab-hidden');
    }
}

function getContext() {
    const url = window.location.href;
    const match = url.match(/app\.ynab\.com\/([^\/]+)\/([^\/]+)/);
    
    if (match) {
        return {
            budgetId: match[1] !== 'null' ? match[1] : null,
            currentPage: match[2]
        };
    }
    return { budgetId: null, currentPage: "unknown" };
}

async function handleSend() {
    const input = document.getElementById('ynab-ai-input');
    const message = input.value.trim();
    if (!message) return;

    input.value = '';
    appendMessage('user', message);
    saveChatHistory();

    const indicator = showTypingIndicator();

    chrome.runtime.sendMessage({
        action: "sendChat",
        message: message,
        context: getContext()
    }, (response) => {
        indicator.remove();
        if (chrome.runtime.lastError) {
            appendMessage('bot', `**Error:** ${chrome.runtime.lastError.message}`);
        } else if (!response.success) {
            appendMessage('bot', `**Server Error:** ${response.error}`);
        } else {
            appendMessage('bot', formatMarkdown(response.reply));
        }
        saveChatHistory();
    });
}

function appendMessage(role, text) {
    const messagesDiv = document.getElementById('ynab-ai-messages');
    const msg = document.createElement('div');
    msg.className = `ai-message ${role}`;
    
    if (role === 'bot') {
        msg.innerHTML = text; // Allow HTML from markdown rendering
    } else {
        msg.textContent = text;
    }
    
    messagesDiv.appendChild(msg);
    messagesDiv.scrollTop = messagesDiv.scrollHeight;
}

function showTypingIndicator() {
    const messagesDiv = document.getElementById('ynab-ai-messages');
    const indicator = document.createElement('div');
    indicator.className = 'ai-message bot typing-indicator';
    indicator.innerHTML = `
        <div class="typing-dot"></div>
        <div class="typing-dot"></div>
        <div class="typing-dot"></div>
    `;
    messagesDiv.appendChild(indicator);
    messagesDiv.scrollTop = messagesDiv.scrollHeight;
    return indicator;
}

// Basic markdown formatting for bold, lists, and code
function formatMarkdown(text) {
    if (!text) return "";
    let html = text
        .replace(/\*\*(.*?)\*\*/g, '<strong>$1</strong>')
        .replace(/\*(.*?)\*/g, '<em>$1</em>')
        .replace(/`(.*?)`/g, '<code>$1</code>')
        .replace(/\n\n/g, '</p><p>')
        .replace(/\n/g, '<br/>');
    
    // Quick list formatting (rudimentary)
    html = html.replace(/(?:^|<br\/>)- (.*?)(?=<br\/>|$)/g, '<li>$1</li>');
    if (html.includes('<li>')) {
        html = html.replace(/<li>/g, '<ul><li>').replace(/<\/li>(?!<li>)/g, '</li></ul>');
    }
    
    return `<p>${html}</p>`;
}

// Persist chat across tab reloads
function saveChatHistory() {
    const messagesDiv = document.getElementById('ynab-ai-messages');
    sessionStorage.setItem('ynabAiChatHistory', messagesDiv.innerHTML);
}

function restoreChatHistory() {
    const saved = sessionStorage.getItem('ynabAiChatHistory');
    if (saved) {
        document.getElementById('ynab-ai-messages').innerHTML = saved;
    }
}

function savePanelWidth(width) {
    localStorage.setItem('ynabAiPanelWidth', width);
}

function restorePanelWidth() {
    const saved = localStorage.getItem('ynabAiPanelWidth');
    if (saved) {
        document.getElementById('ynab-ai-panel').style.width = saved;
    }
}

// Wait for YNAB app to load before injecting
if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', injectUI);
} else {
    injectUI();
}
