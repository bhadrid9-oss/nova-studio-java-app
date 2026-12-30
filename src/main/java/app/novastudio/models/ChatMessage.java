package app.novastudio.models;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ChatMessage(String role, String content, String name, List<JsonNode> toolCalls) {
    public ChatMessage(String role, String content, String name) {
        this(role, content, name, List.of());
    }

    public static ChatMessage system(String content) { return new ChatMessage("system", content, null); }
    public static ChatMessage user(String content) { return new ChatMessage("user", content, null); }
    public static ChatMessage assistant(String content) { return new ChatMessage("assistant", content, null); }
    public static ChatMessage assistantWithTools(String content, List<JsonNode> toolCalls) {
        return new ChatMessage("assistant", content, null, toolCalls == null ? List.of() : toolCalls);
    }
    /** Ollama-style tool result message (role "tool"). */
    public static ChatMessage toolResult(String toolName, String content) {
        return new ChatMessage("tool", content, toolName);
    }
    /** Legacy plain wrapper kept for older callers. */
    public static ChatMessage tool(String content) { return new ChatMessage("user", "TOOL RESULT:\n" + content, null); }

    public ChatMessage {
        if (content == null) content = "";
        if (role == null || role.isBlank()) role = "user";
        if (toolCalls == null) toolCalls = List.of();
    }

    public ChatMessage withContent(String newContent) {
        return new ChatMessage(role, newContent, name, toolCalls);
    }
}
