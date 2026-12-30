package app.novastudio.connectors;

import app.novastudio.bots.Bot;
import app.novastudio.connectors.gmail.GmailConnector;
import app.novastudio.connectors.mcp.McpConfig;
import app.novastudio.connectors.mcp.McpConnector;
import app.novastudio.connectors.mcp.McpServerConfig;
import app.novastudio.memory.MemoryEntry;
import app.novastudio.memory.MemoryWriter;
import app.novastudio.sandbox.SandboxManager;
import app.novastudio.util.AppPaths;
import app.novastudio.util.AppSettings;
import app.novastudio.util.Json;
import app.novastudio.util.SecretStore;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

public final class ConnectorRegistry implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ConnectorRegistry.class);

    /** A connector tool qualified as "connectorId.toolName". */
    public record BotTool(String qualifiedName, Connector connector, ConnectorTool tool) {}

    private final Map<String, Connector> connectors = new LinkedHashMap<>();
    private final AppPaths paths;
    private final AppSettings settings;
    private final SecretStore secrets;
    private final SandboxManager sandboxes;
    private final MemoryWriter memory;
    private ApprovalService approvals = ApprovalService.denyAll();

    public ConnectorRegistry(AppPaths paths, AppSettings settings, SecretStore secrets,
                             SandboxManager sandboxes, MemoryWriter memory) {
        this(paths, settings, secrets, sandboxes, memory, new VSCodeBridge());
    }

    ConnectorRegistry(AppPaths paths, AppSettings settings, SecretStore secrets,
                      SandboxManager sandboxes, MemoryWriter memory, VSCodeBridge vscodeBridge) {
        this.paths = paths;
        this.settings = settings;
        this.secrets = secrets;
        this.sandboxes = sandboxes;
        this.memory = memory;
        register(new CliConnector(sandboxes));
        register(new BlenderConnector(sandboxes));
        register(new VSCodeConnector(sandboxes, vscodeBridge));
        register(new GmailConnector(settings, secrets));
        register(new AntigravityConnector());
        reloadMcp();
    }

    public void setApprovalService(ApprovalService service) {
        if (service != null) this.approvals = service;
    }

    private void register(Connector connector) {
        Connector previous = connectors.put(connector.id(), connector);
        if (previous != null) previous.close();
    }

    public synchronized void reloadMcp() {
        List<String> stale = connectors.keySet().stream().filter(k -> k.startsWith("mcp:")).toList();
        for (String key : stale) {
            Connector c = connectors.remove(key);
            if (c != null) c.close();
        }
        Path file = paths.connectors().resolve("mcp.json");
        for (McpServerConfig config : McpConfig.load(file)) {
            if (config.enabled()) register(new McpConnector(config));
        }
        for (Connector connector : connectors.values()) {
            if (connector instanceof VSCodeConnector vscode) {
                vscode.invalidate();
                vscode.refreshWhenStale(null);
            }
        }
    }

    public List<Connector> all() {
        return List.copyOf(connectors.values());
    }

    public Optional<Connector> get(String id) {
        return Optional.ofNullable(connectors.get(id));
    }

    public List<Connector> enabledFor(Bot bot) {
        List<Connector> out = new ArrayList<>();
        for (String id : bot.connectors()) {
            Connector c = connectors.get(id);
            if (c != null) out.add(c);
        }
        return out;
    }

    public List<BotTool> toolsFor(Bot bot) {
        List<BotTool> out = new ArrayList<>();
        for (Connector connector : enabledFor(bot)) {
            try {
                for (ConnectorTool tool : connector.listTools()) {
                    out.add(new BotTool(connector.id() + "." + tool.name(), connector, tool));
                }
            } catch (Exception e) {
                log.warn("Cannot list tools for connector {}: {}", connector.id(), e.getMessage());
            }
        }
        return out;
    }

    public JsonNode call(Bot bot, String qualifiedTool, JsonNode args) throws ConnectorException {
        int dot = qualifiedTool.indexOf('.');
        if (dot <= 0) throw new ConnectorException("Connector tool must look like 'gmail.search'");
        String connectorId = qualifiedTool.substring(0, dot);
        String toolName = qualifiedTool.substring(dot + 1);
        if (!bot.connectors().contains(connectorId)) {
            throw new ConnectorException("Connector '" + connectorId + "' is not enabled for this bot");
        }
        Connector connector = connectors.get(connectorId);
        if (connector == null) throw new ConnectorException("Unknown connector: " + connectorId);
        ConnectorTool tool = connector.listTools().stream()
                .filter(t -> t.name().equals(toolName)).findFirst()
                .orElseThrow(() -> new ConnectorException("Unknown tool: " + qualifiedTool));
        JsonNode safeArgs = args == null ? Json.object() : args;
        CurrentBotHolder.set(bot);
        try {
            boolean risky = tool.sensitive() || connector.requiresApproval(toolName, safeArgs);
            if (risky && !bot.autoApprove()) {
                String detail = bot.name() + " wants to run " + qualifiedTool + "\n\n"
                        + Json.writePretty(safeArgs);
                if (!approvals.approve("Confirm connector action", detail)) {
                    throw new ConnectorException("Action denied by the user");
                }
            }
            JsonNode result;
            try {
                result = connector.call(toolName, safeArgs);
                memory.append(bot, MemoryEntry.ok("connector " + qualifiedTool,
                        connector.displayName(), Json.write(result), "review the connector result"));
                return result;
            } catch (ConnectorException e) {
                memory.append(bot, MemoryEntry.failed("connector " + qualifiedTool,
                        connector.displayName(), e.getMessage(), "fix connector or ask the user"));
                throw e;
            }
        } finally {
            CurrentBotHolder.clear();
        }
    }

    public void setGmailAuthUrlSink(Consumer<String> sink) {
        Connector c = connectors.get("gmail");
        if (c instanceof GmailConnector gmail) gmail.setAuthUrlSink(sink);
    }

    public Path mcpConfigFile() { return paths.connectors().resolve("mcp.json"); }

    public String statusLine() {
        long available = connectors.values().stream().filter(Connector::isAvailable).count();
        return available + "/" + connectors.size() + " connectors available";
    }

    @Override
    public void close() {
        connectors.values().forEach(Connector::close);
        connectors.clear();
    }
}
