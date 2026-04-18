package com.johnanthony.ynab.service;

import com.johnanthony.ynab.model.ChatRequest;
import com.johnanthony.ynab.tools.YnabToolBean;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Orchestrates the agentic chat path: builds the prompt with contextual
 * parameters, invokes Spring AI's ChatClient (which in turn calls Gemini and
 * runs the tool-call loop), and returns the final text reply.
 *
 * <p><b>Testing note — known coverage gap.</b> The interaction between this
 * class, Spring AI, and the real Gemini API is <i>not</i> exercised by any
 * automated test in this suite. {@link ChatPromptParams} covers parameter
 * derivation, {@link AiExceptionTranslator} covers error classification, and
 * {@code YnabAiServerApplicationTests} verifies bean wiring — but the actual
 * {@code chatClient.prompt()...call().content()} chain, the tool-call loop,
 * and Gemini's wire-format compatibility are detected only by manual use of
 * the Chrome extension. A Spring AI version bump or Gemini schema change can
 * silently break chat without failing CI.
 *
 * <p>See {@code docs/testing-gaps.md} at the monorepo root for the full risk
 * assessment and the WireMock-based remediation plan to apply if the gap
 * starts to bite.
 */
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
		ChatPromptParams params = ChatPromptParams.from(request);

		try {
			return this.chatClient.prompt()
					.system(s -> s.param("budgetId", params.budgetId()).param("currentPage", params.currentPage()))
					.user(request.getMessage())
					.call()
					.content();
		} catch (RuntimeException e) {
			throw AiExceptionTranslator.translate(e);
		}
	}
}
