package com.johnanthony.ynab.model;

import java.util.Map;

public class ChatRequest {
    private String message;
    private Map<String, String> context;

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public Map<String, String> getContext() {
        return context;
    }

    public void setContext(Map<String, String> context) {
        this.context = context;
    }
}
