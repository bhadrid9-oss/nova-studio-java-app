package app.novastudio.connectors;

import app.novastudio.bots.Bot;
import app.novastudio.sandbox.ExecResult;
import app.novastudio.sandbox.Sandbox;
import app.novastudio.sandbox.SandboxException;
import app.novastudio.sandbox.SandboxManager;
import app.novastudio.util.Json;
import app.novastudio.util.ProcessRunner;
import app.novastudio.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Blender runs headless through its official Python API, inside the bot sandbox. */
public final class BlenderConnector implements Connector {
    private final SandboxManager sandboxes;

    public BlenderConnector(SandboxManager sandboxes) { this.sandboxes = sandboxes; }

    @Override public String id() { return "blender"; }
    @Override public String displayName() { return "Blender"; }
    @Override public String description() { return "Render and script Blender scenes headlessly (blender -b --python)."; }
    @Override public boolean isAvailable() { return ProcessRunner.onPath("blender"); }
    @Override public boolean isAuthenticated() { return true; }
    @Override public void authenticate() { }

    @Override
    public List<ConnectorTool> listTools() {
        ObjectNode schema = Json.object();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");
        props.putObject("script").put("type", "string").put("description", "Python script using bpy");
        props.putObject("filename").put("type", "string").put("description", "Stem for the script file");
        props.putObject("timeout_seconds").put("type", "integer").put("description", "30-900 seconds");
        schema.putArray("required").add("script");
        return List.of(new ConnectorTool("run_python",
                "Write and run a bpy script inside the bot sandbox", schema, false));
    }

    @Override
    public JsonNode call(String tool, JsonNode args) throws ConnectorException {
        if (!"run_python".equals(tool)) throw new ConnectorException("Unknown Blender tool: " + tool);
        Bot bot = CurrentBotHolder.get();
        if (bot == null) throw new ConnectorException("No active bot context");
        String script = args.path("script").asText("");
        if (script.isBlank()) throw new ConnectorException("script is required");
        String stem = Strings.slugify(args.path("filename").asText("script"));
        int timeout = Math.max(30, Math.min(900, args.path("timeout_seconds").asInt(180)));
        try {
            Sandbox sandbox = sandboxes.get(bot);
            Path dir = sandbox.workspace().resolve(".nova/blender");
            Files.createDirectories(dir);
            Path file = dir.resolve(stem + ".py");
            Files.writeString(file, script);
            ExecResult result = sandbox.exec(
                    List.of("blender", "-b", "--python", "/work/.nova/blender/" + file.getFileName()),
                    java.util.Map.of(), Duration.ofSeconds(timeout));
            ObjectNode out = Json.object();
            out.put("exit_code", result.exitCode());
            out.put("timed_out", result.timedOut());
            out.put("script", ".nova/blender/" + file.getFileName());
            String output = result.output();
            out.put("output", output.length() > 40_000 ? output.substring(0, 40_000) + "\n…(truncated)" : output);
            return out;
        } catch (Exception e) {
            throw new ConnectorException("Blender failed: " + e.getMessage(), e);
        }
    }
}
