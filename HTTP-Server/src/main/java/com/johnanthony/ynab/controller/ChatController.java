package com.johnanthony.ynab.controller;

import com.johnanthony.ynab.model.ChatRequest;
import com.johnanthony.ynab.model.ChatResponse;
import com.johnanthony.ynab.service.ChatService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping("/chat")
    public ChatResponse chat(@RequestBody ChatRequest request) {
        try {
            String reply = chatService.generateResponse(request);
            return new ChatResponse(reply);
        } catch (Exception e) {
            String errorMessage = e.getMessage();
            Throwable rootCause = e.getCause();
            while (rootCause != null) {
                errorMessage = rootCause.getMessage();
                rootCause = rootCause.getCause();
            }

            if (errorMessage != null && errorMessage.contains("429")) {
                return new ChatResponse("⚠️ **API Quota Exceeded:** The AI rate limit has been reached. Please check your Google Cloud API usage or billing details and try again later.");
            }
            if (errorMessage != null && errorMessage.contains("400") && errorMessage.contains("API key")) {
                return new ChatResponse("⚠️ **Invalid API Key:** The configured Google Gemini API key is invalid or missing.");
            }
            
            return new ChatResponse("⚠️ **Server Error:** " + errorMessage);
        }
    }
}
