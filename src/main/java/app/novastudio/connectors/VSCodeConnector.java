package app.novastudio.connectors;

import app.novastudio.bots.Bot;
import app.novastudio.sandbox.SandboxPaths;
import app.novastudio.sandbox.SandboxManager;
import app.novastudio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * VS Code bridge: talks to the local-only companion extension over 127.0.0.1
 * (see extensions/vscode-nova). Availability comes from the extension's own
 * loopback server, never merely from a CLI being on PATH.
 */
public final class VSCodeConnector implements Connector {
    private static final long PROBE_TTL_MILLIS = 2_000;

    private final SandboxManager sandboxes;
    private final VSCodeBridge bridge;

    private volatile boolean available;
    private volatile long lastProbeMillis;
    private final AtomicLong generation = new AtomicLong();
    private final AtomicBoolean probing = new AtomicBoolean(false);
    private final List<Runnable> waiters = new ArrayList<>();

    public VSCodeConnector(SandboxManager sandboxes) {
        this(sandboxes, new VSCodeBridge());
    }

    public VSCodeConnector(SandboxManager sandboxes, VSCodeBridge bridge) {
        this.sandboxes = sandboxes;
        this.bridge = bridge;
    }

    @Override public String id() { return "vscode"; }
    @Override public String displayName() { return "VS Code"; }
    @Override public String description() {
        return "Open files, list editors, run tasks and read diagnostics through the local VS Code companion extension.";
    }

    @Override
    public boolean isAvailable() {
        refreshWhenStale(null);
        return available;
    }

    @Override
    public boolean isAuthenticated() {
        return available;
    }

    @Override
    public void authenticate() throws ConnectorException {
        if (!bridge.health()) {
            throw new ConnectorException("VS Code bridge extension is not responding. Run "
                    + "scripts/install-vscode-bridge.sh, reload VS Code, and click Reload MCP.");
        }
        available = true;
        lastProbeMillis = System.currentTimeMillis();
    }

    /** Forces the next availability check to probe the extension server again. */
    public void invalidate() {
        generation.incrementAndGet();
        lastProbeMillis = 0;
    }

    /**
     * Checks the bridge off the JavaFX thread when the cached status is stale.
     * The callback runs on the probe thread; callers update UI via Platform.runLater.
     */
    public void refreshWhenStale(Runnable onDone) {
        if (!stale()) return;
        boolean start = probing.compareAndSet(false, true);
        if (onDone != null) {
            synchronized (waiters) { waiters.add(onDone); }
        }
        if (!start) return;
        long expectedGeneration = generation.get();
        Thread.ofVirtual().name("vscode-bridge-probe").start(() -> {
            boolean ok;
            try {
                ok = bridge.health();
            } catch (Exception e) {
                ok = false;
            }
            boolean fresh = expectedGeneration == generation.get();
            if (fresh) {
                available = ok;
                lastProbeMillis = System.currentTimeMillis();
            }
            probing.set(false);
            List<Runnable> callbacks;
            synchronized (waiters) {
                callbacks = new ArrayList<>(waiters);
                waiters.clear();
            }
            for (Runnable callback : callbacks) {
                try {
                    callback.run();
                } catch (Exception ignored) {
                    // UI callback failures must not break the bridge probe thread.
                }
            }
        });
    }

    /** Blocking probe used by tests and explicit authentication. */
    boolean probeNow() {
        boolean ok = bridge.health();
        available = ok;
        lastProbeMillis = System.currentTimeMillis();
        return ok;
    }

    private boolean stale() {
        long at = lastProbeMillis;
        return at == 0 || System.currentTimeMillis() - at > PROBE_TTL_MILLIS;
    }

    @Override
    public List<ConnectorTool> listTools() {
        ObjectNode open = Json.object();
        open.put("type", "object");
        ObjectNode openProps = open.putObject("properties");
        openProps.putObject("path").put("type", "string")
                .put("description", "Workspace-relative path, or an absolute local path (outside workspace asks first)");
        openProps.putObject("line").put("type", "integer")
                .put("description", "Optional 1-based line to reveal");
        open.putArray("required").add("path");

        ObjectNode task = Json.object();
        task.put("type", "object");
        task.putObject("properties").putObject("task").put("type", "string")
                .put("description", "Task label from .vscode/tasks.json");
        task.putArray("required").add("task");

        ObjectNode list = Json.object();
        list.put("type", "object");

        ObjectNode diagnostics = Json.object();
        diagnostics.put("type", "object");
        diagnostics.putObject("properties").putObject("path").put("type", "string")
                .put("description", "Optional workspace-relative or absolute file; omit for the whole workspace");

        return List.of(
                new ConnectorTool("open_file",
                        "Open a file in VS Code, optionally at a line. Opening a file outside the workspace asks first.",
                        open, false),
                new ConnectorTool("list_editors",
                        "List open editors and workspace folders in VS Code", list, false),
                new ConnectorTool("run_task",
                        "Run an existing VS Code task by name (asks first)", task, true),
                new ConnectorTool("diagnostics",
                        "Read VS Code diagnostics for a file or the workspace", diagnostics, false));
    }

    @Override
    public boolean requiresApproval(String tool, JsonNode args) {
        if ("run_task".equals(tool)) return true;
        if (!"open_file".equals(tool)) return false;
        Bot bot = CurrentBotHolder.get();
        if (bot == null) return true;
        try {
            Path workspace = sandboxes.get(bot).workspace();
            Path file = resolveOpenPath(workspace, args == null ? "" : args.path("path").asText(""));
            return !SandboxPaths.isInside(workspace, file);
        } catch (Exception e) {
            // Invalid paths are rejected by call(); do not prompt for them.
            return false;
        }
    }

    @Override
    public JsonNode call(String tool, JsonNode args) throws ConnectorException {
        Bot bot = CurrentBotHolder.get();
        if (bot == null) throw new ConnectorException("No active bot context");
        JsonNode a = args == null ? Json.object() : args;
        try {
            Path workspace = sandboxes.get(bot).workspace();
            return switch (tool) {
                case "open_file" -> {
                    Path file = resolveOpenPath(workspace, a.path("path").asText(""));
                    Integer line = a.hasNonNull("line") ? Math.max(1, a.path("line").asInt(1)) : null;
                    yield bridge.openFile(file.toString(), line);
                }
                case "list_editors" -> bridge.listEditors();
                case "run_task" -> {
                    String task = a.path("task").asText("").trim();
                    if (task.isBlank()) throw new ConnectorException("task is required");
                    yield bridge.runTask(task);
                }
                case "diagnostics" -> {
                    String raw = a.path("path").asText("").trim();
                    String target = raw.isBlank() ? null : resolveOpenPath(workspace, raw).toString();
                    yield bridge.diagnostics(target);
                }
                default -> throw new ConnectorException("Unknown VS Code tool: " + tool);
            };
        } catch (ConnectorException e) {
            throw e;
        } catch (SandboxPaths.Violation e) {
            throw new ConnectorException(e.getMessage(), e);
        } catch (Exception e) {
            throw new ConnectorException("VS Code bridge failed: " + e.getMessage(), e);
        }
    }

    private static Path resolveOpenPath(Path workspace, String raw) throws SandboxPaths.Violation {
        if (raw == null || raw.isBlank()) throw new SandboxPaths.Violation("path is required");
        if (raw.indexOf('\0') >= 0) throw new SandboxPaths.Violation("Path contains a NUL byte");
        Path candidate;
        try {
            candidate = Path.of(raw);
        } catch (Exception e) {
            throw new SandboxPaths.Violation("Invalid path: " + raw);
        }
        if (candidate.isAbsolute()) return candidate.toAbsolutePath().normalize();
        return SandboxPaths.resolve(workspace, raw);
    }
}
