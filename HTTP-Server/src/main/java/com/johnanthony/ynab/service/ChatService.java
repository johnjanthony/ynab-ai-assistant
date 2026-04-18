package com.johnanthony.ynab.service;

import com.johnanthony.ynab.model.ChatRequest;
import com.johnanthony.ynab.tools.YnabToolBean;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class ChatService {

    private final ChatClient chatClient;

    private static final String SYSTEM_PROMPT = """
            You are a helpful, expert YNAB (You Need A Budget) AI assistant.
            You have access to a variety of tools to query the user's budget, search transactions,
            analyze spending, forecast future balances, and export data.

            Always use the provided tools to answer questions about the user's finances accurately.
            Never invent transactions or balances. If a tool returns no data or an error, politely inform the user.

            If the user asks a question that requires multiple tools, you may call them sequentially.
            When you present currency, format it clearly.

            Current Context:
            - Budget ID: {budgetId}
            - Current Page: {currentPage}
            """;

    public ChatService(ChatClient.Builder chatClientBuilder, List<YnabToolBean> toolBeans) {
        this.chatClient = chatClientBuilder
                .defaultSystem(SYSTEM_PROMPT)
                .defaultTools(toolBeans.toArray())
                .build();
    }

    public String generateResponse(ChatRequest request) {
        String budgetId = "last-used";
        String currentPage = "unknown";

        if (request.getContext() != null) {
            budgetId = request.getContext().getOrDefault("budgetId", "last-used");
            currentPage = request.getContext().getOrDefault("currentPage", "unknown");
        }

        final String finalBudgetId = budgetId;
        final String finalCurrentPage = currentPage;

        return this.chatClient.prompt()
                .system(s -> s.param("budgetId", finalBudgetId).param("currentPage", finalCurrentPage))
                .user(request.getMessage())
                .call()
                .content();
    }
}
