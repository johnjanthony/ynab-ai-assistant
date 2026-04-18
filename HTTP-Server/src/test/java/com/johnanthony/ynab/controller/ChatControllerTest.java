package com.johnanthony.ynab.controller;

import com.johnanthony.ynab.model.ChatRequest;
import com.johnanthony.ynab.model.ChatResponse;
import com.johnanthony.ynab.service.ChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatControllerTest {

	private ChatService chatService;
	private ChatController controller;

	@BeforeEach
	void setUp() {
		chatService = mock(ChatService.class);
		controller = new ChatController(chatService);
	}

	private ChatRequest req(String message) {
		ChatRequest r = new ChatRequest();
		r.setMessage(message);
		return r;
	}

	@Test
	@DisplayName("Happy path: ChatService reply is wrapped in ChatResponse unchanged")
	void returnsReplyOnSuccess() {
		when(chatService.generateResponse(org.mockito.ArgumentMatchers.any())).thenReturn("Your balance is $1,234.56");

		ChatResponse result = controller.chat(req("What's my balance?"));

		assertThat(result.getReply()).isEqualTo("Your balance is $1,234.56");
	}

	@Test
	@DisplayName("429 error: string-match on message surfaces a user-friendly quota-exceeded warning")
	void errorWith429ReturnsQuotaMessage() {
		when(chatService.generateResponse(org.mockito.ArgumentMatchers.any()))
				.thenThrow(new RuntimeException("HTTP 429 Too Many Requests"));

		ChatResponse result = controller.chat(req("hi"));

		assertThat(result.getReply()).contains("API Quota Exceeded");
	}

	@Test
	@DisplayName("400 + 'API key' error: string-match surfaces an invalid-key warning")
	void errorWith400AndApiKeyReturnsInvalidKeyMessage() {
		when(chatService.generateResponse(org.mockito.ArgumentMatchers.any()))
				.thenThrow(new RuntimeException("HTTP 400: invalid API key provided"));

		ChatResponse result = controller.chat(req("hi"));

		assertThat(result.getReply()).contains("Invalid API Key");
	}

	@Test
	@DisplayName("Other errors fall through to a generic Server Error reply with the root-cause message")
	void errorFallsThroughToServerError() {
		when(chatService.generateResponse(org.mockito.ArgumentMatchers.any()))
				.thenThrow(new RuntimeException("something else broke"));

		ChatResponse result = controller.chat(req("hi"));

		assertThat(result.getReply()).startsWith("\u26A0\uFE0F **Server Error:**").contains("something else broke");
	}

	@Test
	@DisplayName("Root cause is unwrapped: deepest cause's message is used, not the wrapper's")
	void unwrapsRootCause() {
		Throwable root = new RuntimeException("HTTP 429 inner");
		Throwable middle = new RuntimeException("middle wrapper", root);
		Throwable outer = new RuntimeException("outer wrapper", middle);
		when(chatService.generateResponse(org.mockito.ArgumentMatchers.any())).thenThrow(new RuntimeException("top", outer));

		ChatResponse result = controller.chat(req("hi"));

		assertThat(result.getReply()).contains("API Quota Exceeded");
	}
}
