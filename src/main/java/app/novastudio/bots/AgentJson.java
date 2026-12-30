package app.novastudio.bots;

import app.novastudio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;

/** Parses tiny-model JSON output and builds the structured-output schema. */
public final class AgentJson {
    private AgentJson() {}

    public static AgentStep parse(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                text = text.substring(firstNewline + 1, lastFence).trim();
            }
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) text = text.substring(start, end + 1);
        JsonNode node = Json.treeOrNull(text);
        if (node == null || !node.isObject()) return null;
        String thought = node.path("thought").asText("");
        String say = node.path("say").asText("");
        String tool = node.path("tool").asText("");
        JsonNode args = node.path("args");
        if (!args.isObject()) args = Json.object();
        return new AgentStep(thought, say, tool, args);
    }

    public static ObjectNode stepSchema(List<String> toolNames) {
        ObjectNode schema = Json.object();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("thought").put("type", "string");
        props.putObject("say").put("type", "string");
        ArrayNode names = props.putObject("tool").put("type", "string").putArray("enum");
        for (String name : toolNames) names.add(name);
        if (!toolNames.contains("finish")) names.add("finish");
        props.putObject("args").put("type", "object");
        schema.putArray("required").add("thought").add("tool");
        schema.put("additionalProperties", false);
        return schema;
    }
}
