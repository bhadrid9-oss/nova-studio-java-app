package app.novastudio.connectors;

import app.novastudio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * Clean stub. The vendor does not document a stable CLI/extension contract we
 * can safely target; see NOTES.md. It never pretends to work.
 */
public final class AntigravityConnector implements Connector {
    @Override public String id() { return "antigravity"; }
    @Override public String displayName() { return "Antigravity"; }
    @Override public String description() {
        return "Not available yet — no documented CLI or extension interface for Nova Studio to target.";
    }
    @Override public boolean isAvailable() { return false; }
    @Override public boolean isAuthenticated() { return false; }

    @Override
    public void authenticate() throws ConnectorException {
        throw new ConnectorException("Antigravity is not available yet.");
    }

    @Override public List<ConnectorTool> listTools() { return List.of(); }

    @Override
    public JsonNode call(String tool, JsonNode args) throws ConnectorException {
        throw new ConnectorException("Antigravity is not available yet.");
    }
}
