package com.johnanthony.ynab.model;

import java.util.Map;

public class ChatRequest {
    private String message;
    private Map<String, String> context;
    private String model;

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

    /**
     * Optional per-request Gemini model override. When null or blank, the
     * server falls back to its configured default. When set, the server
     * validates against the allow-list in {@code ModelRegistry} and either
     * applies it via Spring AI's per-call options or throws
     * {@code BadInputException}.
     */
    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }
}
