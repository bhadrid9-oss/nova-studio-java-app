package app.novastudio.connectors;

import com.fasterxml.jackson.databind.JsonNode;

public record ConnectorTool(String name, String description, JsonNode inputSchema, boolean sensitive) {
    public ConnectorTool {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Tool needs a name");
        if (description == null) description = "";
        if (inputSchema == null) inputSchema = app.novastudio.util.Json.object();
    }
}
