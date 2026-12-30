package app.novastudio.connectors;

import app.novastudio.sandbox.ExecResult;
import app.novastudio.sandbox.Sandbox;
import app.novastudio.sandbox.SandboxException;
import app.novastudio.sandbox.SandboxManager;
import app.novastudio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.util.List;

/** Per-bot opt-in shell connector. Every call is approved unless auto-approve is on. */
public final class CliConnector implements Connector {
    private final SandboxManager sandboxes;

    public CliConnector(SandboxManager sandboxes) { this.sandboxes = sandboxes; }

    @Override public String id() { return "cli"; }
    @Override public String displayName() { return "Local CLI"; }
    @Override public String description() { return "Run shell commands inside this bot's sandbox."; }
    @Override public boolean isAvailable() { return true; }
    @Override public boolean isAuthenticated() { return true; }
    @Override public void authenticate() { }

    @Override
    public List<ConnectorTool> listTools() {
        ObjectNode schema = Json.object();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("command").put("type", "string").put("description", "Shell command to run inside the sandbox");
        props.putObject("timeout_seconds").put("type", "integer").put("description", "1-300 seconds");
        schema.putArray("required").add("command");
        return List.of(new ConnectorTool("run", "Run a command in the bot sandbox", schema, true));
    }

    @Override
    public JsonNode call(String tool, JsonNode args) throws ConnectorException {
        if (!"run".equals(tool)) throw new ConnectorException("Unknown CLI tool: " + tool);
        String command = args.path("command").asText("");
        if (command.isBlank()) throw new ConnectorException("command is required");
        int timeout = Math.max(1, Math.min(300, args.path("timeout_seconds").asInt(60)));
        try {
            Sandbox sandbox = sandboxes.get(CurrentBotHolder.get());
            ExecResult result = sandbox.shell(command, Duration.ofSeconds(timeout));
            ObjectNode out = Json.object();
            out.put("exit_code", result.exitCode());
            out.put("timed_out", result.timedOut());
            out.put("output", truncate(result.output(), 40_000));
            return out;
        } catch (SandboxException e) {
            throw new ConnectorException("Sandbox failed: " + e.getMessage(), e);
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "\n…(truncated)";
    }
}
