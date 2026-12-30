package app.novastudio.bots;

import com.fasterxml.jackson.databind.JsonNode;

public record AgentStep(String thought, String say, String tool, JsonNode args) {
    public boolean hasSay() { return say != null && !say.isBlank(); }
    public boolean wantsFinish() { return tool == null || tool.isBlank() || tool.equalsIgnoreCase("finish"); }
}
