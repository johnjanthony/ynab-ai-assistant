package com.johnanthony.ynab.controller;

import com.johnanthony.ynab.model.ChatRequest;
import com.johnanthony.ynab.model.ChatResponse;
import com.johnanthony.ynab.service.ChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
}
