package app.novastudio.bots;

import app.novastudio.sandbox.ExecResult;
import app.novastudio.models.ChatChunk;
import com.fasterxml.jackson.databind.JsonNode;

/** Callback surface for both the agent loop and plain streaming chat. */
public interface AgentListener {
    default void onStatus(String status) {}
    default void onToken(String token) {}
    default void onThinking(String token) {}
    default void onAssistant(String text) {}
    default void onToolCall(String tool, JsonNode args) {}
    default void onToolResult(String tool, boolean ok, String output) {}
    default void onSwitch(String message) {}
    default void onStep(int step, int maxSteps) {}
    default void onDone(String reason) {}
    default void onError(String message) {}

    default void onChunk(ChatChunk chunk) {
        if (chunk.hasContent()) onToken(chunk.content());
        if (chunk.hasThinking()) onThinking(chunk.thinking());
    }

    default void onExec(ExecResult result) {}
}
