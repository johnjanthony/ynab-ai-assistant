package com.johnanthony.ynab.tools;

/**
 * Marker for beans carrying @Tool-annotated methods that should be exposed
 * to both the MCP endpoint and the agentic ChatClient. Consolidates the
 * tool-list registration: McpConfig and ChatService inject List&lt;YnabToolBean&gt;
 * rather than naming each tool class twice.
 */
public interface YnabToolBean {
}
