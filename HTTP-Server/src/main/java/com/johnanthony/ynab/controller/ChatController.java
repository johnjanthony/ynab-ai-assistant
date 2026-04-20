package com.johnanthony.ynab.controller;

import com.johnanthony.ynab.model.ChatRequest;
import com.johnanthony.ynab.model.ChatResponse;
import com.johnanthony.ynab.service.ChatService;
import com.johnanthony.ynab.service.ModelRegistry;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ChatController {

	private final ChatService chatService;
	private final ModelRegistry modelRegistry;

	public ChatController(ChatService chatService, ModelRegistry modelRegistry) {
		this.chatService = chatService;
		this.modelRegistry = modelRegistry;
	}

	@PostMapping("/chat")
	public ChatResponse chat(@RequestBody ChatRequest request) {
		return new ChatResponse(chatService.generateResponse(request));
	}

	/**
	 * Exposes the allowed Gemini models + current default so the Chrome
	 * extension can populate its model-selector dropdown without hardcoding
	 * the list. The default is always present in {@code models}; entries
	 * are returned in configured order.
	 */
	@GetMapping("/models")
	public Map<String, Object> models() {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("models", modelRegistry.allowedModels());
		out.put("default", modelRegistry.defaultModel());
		return out;
	}
}
