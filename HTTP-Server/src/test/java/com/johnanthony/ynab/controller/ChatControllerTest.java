package com.johnanthony.ynab.controller;

import com.johnanthony.ynab.model.ChatRequest;
import com.johnanthony.ynab.model.ChatResponse;
import com.johnanthony.ynab.service.ChatService;
import com.johnanthony.ynab.service.ModelRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatControllerTest {

	private ChatService chatService;
	private ModelRegistry modelRegistry;
	private ChatController controller;

	@BeforeEach
	void setUp() {
		chatService = mock(ChatService.class);
		modelRegistry = mock(ModelRegistry.class);
		controller = new ChatController(chatService, modelRegistry);
	}

	private ChatRequest req(String message) {
		ChatRequest r = new ChatRequest();
		r.setMessage(message);
		return r;
	}

	@Test
	@DisplayName("Happy path: ChatService reply is wrapped in ChatResponse unchanged")
	void returnsReplyOnSuccess() {
		when(chatService.generateResponse(any())).thenReturn("Your balance is $1,234.56");

		ChatResponse result = controller.chat(req("What's my balance?"));

		assertThat(result.getReply()).isEqualTo("Your balance is $1,234.56");
	}

	@Test
	@DisplayName("Controller does NOT catch exceptions — propagation to ChatExceptionHandler is part of the contract")
	void exceptionsPropagateForAdviceToHandle() {
		when(chatService.generateResponse(any())).thenThrow(new RuntimeException("something broke"));

		org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.chat(req("hi")))
				.isInstanceOf(RuntimeException.class)
				.hasMessageContaining("something broke");
	}

	@Test
	@DisplayName("GET /api/models returns the allow-list and default from ModelRegistry — extension dropdown data source")
	void modelsEndpointReturnsRegistryContents() {
		when(modelRegistry.allowedModels()).thenReturn(List.of("gemini-2.5-flash", "gemini-2.5-pro"));
		when(modelRegistry.defaultModel()).thenReturn("gemini-2.5-flash");

		Map<String, Object> out = controller.models();

		assertThat(out).containsEntry("default", "gemini-2.5-flash");
		assertThat((List<String>) out.get("models")).containsExactly("gemini-2.5-flash", "gemini-2.5-pro");
	}
}
