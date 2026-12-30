package app.novastudio.models;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public record ChatChunk(String content, String thinking, boolean done, String doneReason,
                        List<JsonNode> toolCalls) {
    public ChatChunk(String content, String thinking, boolean done, String doneReason) {
        this(content, thinking, done, doneReason, List.of());
    }

    public static ChatChunk token(String content) { return new ChatChunk(content, null, false, null); }
    public static ChatChunk thinking(String text) { return new ChatChunk(null, text, false, null); }
    public static ChatChunk done(String reason) { return new ChatChunk(null, null, true, reason); }
    public static ChatChunk toolCalls(List<JsonNode> calls) {
        return new ChatChunk(null, null, false, null, calls == null ? List.of() : calls);
    }

    public boolean hasContent() {
        return content != null && !content.isEmpty();
    }

    public boolean hasThinking() {
        return thinking != null && !thinking.isEmpty();
    }

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }
}
