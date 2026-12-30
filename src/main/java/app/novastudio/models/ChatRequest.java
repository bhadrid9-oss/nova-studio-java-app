package app.novastudio.models;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record ChatRequest(
        String model,
        List<ChatMessage> messages,
        JsonNode format,
        Map<String, Object> options,
        String keepAlive,
        List<JsonNode> tools,
        JsonNode toolChoice
) {
    public ChatRequest {
        if (messages == null) messages = List.of();
        if (options == null) options = new LinkedHashMap<>();
        if (keepAlive == null || keepAlive.isBlank()) keepAlive = "20m";
        if (tools == null) tools = List.of();
    }

    /** Legacy 5-arg constructor. */
    public ChatRequest(String model, List<ChatMessage> messages, JsonNode format,
                       Map<String, Object> options, String keepAlive) {
        this(model, messages, format, options, keepAlive, List.of(), null);
    }

    /** 6-arg constructor without tool_choice. */
    public ChatRequest(String model, List<ChatMessage> messages, JsonNode format,
                       Map<String, Object> options, String keepAlive, List<JsonNode> tools) {
        this(model, messages, format, options, keepAlive, tools, null);
    }

    public static ChatRequest of(String model, List<ChatMessage> messages) {
        return new ChatRequest(model, messages, null, Map.of("temperature", 0.6), "20m");
    }

    public ChatRequest withModel(String newModel) {
        return new ChatRequest(newModel, messages, format, options, keepAlive, tools, toolChoice);
    }

    public ChatRequest withMessages(List<ChatMessage> newMessages) {
        return new ChatRequest(model, newMessages, format, options, keepAlive, tools, toolChoice);
    }

    public ChatRequest withFormat(JsonNode newFormat) {
        return new ChatRequest(model, messages, newFormat, options, keepAlive, tools, toolChoice);
    }

    public ChatRequest withKeepAlive(String newKeepAlive) {
        return new ChatRequest(model, messages, format, options, newKeepAlive, tools, toolChoice);
    }

    public ChatRequest withTools(List<JsonNode> newTools) {
        return new ChatRequest(model, messages, format, options, keepAlive,
                newTools == null ? List.of() : newTools, toolChoice);
    }

    /** Ollama/OpenAI tool_choice: "auto", "none", "required" or {"type":"function","function":{"name":...}}. */
    public ChatRequest withToolChoice(JsonNode newToolChoice) {
        return new ChatRequest(model, messages, format, options, keepAlive, tools, newToolChoice);
    }

    public ChatRequest withOption(String key, Object value) {
        Map<String, Object> next = new LinkedHashMap<>(options);
        next.put(key, value);
        return new ChatRequest(model, messages, format, next, keepAlive, tools, toolChoice);
    }
}
