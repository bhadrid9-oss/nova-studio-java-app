package app.novastudio.bots;

import app.novastudio.builder.Builder;
import app.novastudio.builder.BuilderException;
import app.novastudio.builder.ReaBuilder;
import app.novastudio.connectors.ApprovalService;
import app.novastudio.connectors.ConnectorRegistry;
import app.novastudio.memory.MemoryEntry;
import app.novastudio.memory.MemoryWriter;
import app.novastudio.sandbox.ExecResult;
import app.novastudio.sandbox.Sandbox;
import app.novastudio.sandbox.SandboxException;
import app.novastudio.sandbox.SandboxManager;
import app.novastudio.sandbox.SandboxPaths;
import app.novastudio.util.AppSettings;
import app.novastudio.util.Json;
import app.novastudio.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Built-in agent tools. File tools are confined to the workspace; commands run
 * through the bot's sandbox; sensitive operations go through the approval hook.
 * Every tool has a real JSON schema (with required fields) for Ollama's native
 * tools parameter, plus a validate() check that produces model-readable errors.
 */
public final class ToolRegistry {
    public record ToolSpec(String name, String description, String usage, JsonNode schema) {}

    /** Tools offered to small models (<= ~2B params): keep it minimal. */
    public static final List<String> SMALL_TOOLS = List.of("list_files", "read_file", "write_file", "finish");

    private final BotWorkspace workspaces;
    private final SandboxManager sandboxes;
    private final MemoryWriter memory;
    private final ConnectorRegistry connectors;
    private final Builder builder;
    private final AppSettings settings;
    private ApprovalService approvals = ApprovalService.denyAll();

    public ToolRegistry(BotWorkspace workspaces, SandboxManager sandboxes, MemoryWriter memory,
                        ConnectorRegistry connectors, AppSettings settings) {
        this.workspaces = workspaces;
        this.sandboxes = sandboxes;
        this.memory = memory;
        this.connectors = connectors;
        this.settings = settings;
        this.builder = new ReaBuilder();
    }

    public void setApprovalService(ApprovalService approvals) {
        if (approvals != null) this.approvals = approvals;
    }

    // ------------------------------------------------------------------ schemas

    private static ObjectNode schema(ObjectNode properties, String... required) {
        ObjectNode schema = Json.object();
        schema.put("type", "object");
        schema.set("properties", properties);
        ArrayNode req = schema.putArray("required");
        for (String r : required) req.add(r);
        return schema;
    }

    private static ObjectNode propString(String description) {
        ObjectNode p = Json.object();
        p.put("type", "string");
        p.put("description", description);
        return p;
    }

    private static ObjectNode propInt(String description) {
        ObjectNode p = Json.object();
        p.put("type", "integer");
        p.put("description", description);
        return p;
    }

    public static List<ToolSpec> builtinSpecs() {
        List<ToolSpec> specs = new ArrayList<>();

        ObjectNode listProps = Json.object();
        listProps.set("path", propString("Folder to list, relative to the workspace. Default \".\""));
        specs.add(new ToolSpec("list_files", "List files in the bot workspace.",
                "{\"path\":\".\"}", schema(listProps)));

        ObjectNode readProps = Json.object();
        readProps.set("path", propString("File to read, relative to the workspace, e.g. \"note.txt\""));
        readProps.set("max_bytes", propInt("Optional cap on bytes returned."));
        specs.add(new ToolSpec("read_file", "Read a text file from the bot workspace.",
                "{\"path\":\"note.txt\"}", schema(readProps, "path")));

        ObjectNode writeProps = Json.object();
        writeProps.set("path", propString("File to write, relative to the workspace. If omitted, \"note.txt\" is used."));
        writeProps.set("content", propString("Full text content of the file."));
        specs.add(new ToolSpec("write_file", "Write a text file in the bot workspace. Never overwrites an existing file without asking.",
                "{\"path\":\"note.txt\",\"content\":\"hello\"}", schema(writeProps, "content")));

        ObjectNode cmdProps = Json.object();
        cmdProps.set("command", propString("Shell command to run inside the sandbox."));
        cmdProps.set("timeout_seconds", propInt("1-300 seconds."));
        specs.add(new ToolSpec("run_command", "Run a shell command inside the bot sandbox.",
                "{\"command\":\"ls -la\"}", schema(cmdProps, "command")));

        ObjectNode instProps = Json.object();
        instProps.set("ecosystem", propString("pip, npm or cargo."));
        instProps.set("package", propString("Package name."));
        instProps.set("estimated_mb", propInt("Estimated download size in MB; installs over 500 MB ask first."));
        specs.add(new ToolSpec("install_package", "Install a tool inside this bot only (sandbox-only install).",
                "{\"ecosystem\":\"pip\",\"package\":\"requests\"}", schema(instProps, "ecosystem", "package")));

        ObjectNode delProps = Json.object();
        delProps.set("path", propString("File to delete, relative to the workspace."));
        specs.add(new ToolSpec("delete_file", "Delete one file in the workspace (asks first).",
                "{\"path\":\"old.txt\"}", schema(delProps, "path")));

        ObjectNode planProps = Json.object();
        planProps.set("plan", propString("New numbered plan text for the Plan section of agents.md."));
        specs.add(new ToolSpec("update_plan", "Rewrite the Plan section of agents.md. Use at most once per request.",
                "{\"plan\":\"1. do x\"}", schema(planProps, "plan")));

        ObjectNode reaProps = Json.object();
        reaProps.set("request", propString("What the REA builder should create."));
        specs.add(new ToolSpec("rea", "Ask the external REA builder to create something bigger (asks first).",
                "{\"request\":\"recreate this app\"}", schema(reaProps, "request")));

        ObjectNode finProps = Json.object();
        finProps.set("summary", propString("Final answer to show the user."));
        specs.add(new ToolSpec("finish", "Stop and give the user the final answer.",
                "{\"summary\":\"done\"}", schema(finProps)));

        return specs;
    }

    /**
     * Minimal tool set for small models, with one example embedded in each
     * description — tiny models copy examples far more reliably than rules.
     */
    public static List<ToolSpec> smallSpecs() {
        List<ToolSpec> specs = new ArrayList<>();

        ObjectNode listProps = Json.object();
        listProps.set("path", propString("Relative folder, e.g. \".\""));
        specs.add(new ToolSpec("list_files", "List files in the workspace. Example: {\"path\":\".\"}",
                "{\"path\":\".\"}", schema(listProps)));

        ObjectNode readProps = Json.object();
        readProps.set("path", propString("Relative file name, e.g. \"note.txt\" — never absolute"));
        specs.add(new ToolSpec("read_file", "Read a file. Example: {\"path\":\"note.txt\"}",
                "{\"path\":\"note.txt\"}", schema(readProps, "path")));

        ObjectNode writeProps = Json.object();
        writeProps.set("path", propString("Relative file name; if the user did not name a file, use \"note.txt\" — never absolute"));
        writeProps.set("content", propString("The full text to write into the file"));
        specs.add(new ToolSpec("write_file",
                "Write a file. Example: {\"path\":\"note.txt\",\"content\":\"hello\"}. If the user did not name a file, use note.txt.",
                "{\"path\":\"note.txt\",\"content\":\"hello\"}", schema(writeProps, "content")));

        ObjectNode finProps = Json.object();
        finProps.set("summary", propString("The final answer to show the user"));
        specs.add(new ToolSpec("finish", "End with the final answer. Example: {\"summary\":\"done\"}",
                "{\"summary\":\"done\"}", schema(finProps, "summary")));

        return specs;
    }

    /** Example argument string for a tool, used in validation error feedback. */
    public static String usageFor(String tool) {
        for (ToolSpec s : List.of(smallSpecs(), builtinSpecs()).stream().flatMap(List::stream).toList()) {
            if (s.name().equals(tool)) return s.usage();
        }
        return "{}";
    }

    public List<ToolSpec> specs(Bot bot) {
        return specs(bot, false);
    }

    public List<ToolSpec> specs(Bot bot, boolean small) {
        List<ToolSpec> specs = new ArrayList<>(small ? smallSpecs() : builtinSpecs());
        if (!small && connectors != null) {
            for (ConnectorRegistry.BotTool tool : connectors.toolsFor(bot)) {
                specs.add(new ToolSpec(tool.qualifiedName(),
                        tool.tool().description() + " (connector; " + (tool.tool().sensitive() ? "asks first" : "safe") + ")",
                        "{}", tool.tool().inputSchema()));
            }
        }
        return specs;
    }

    /** Ollama-native tools array: [{"type":"function","function":{...}}]. */
    public static ArrayNode toolsJson(List<ToolSpec> specs) {
        ArrayNode tools = Json.MAPPER.createArrayNode();
        for (ToolSpec spec : specs) {
            ObjectNode tool = tools.addObject();
            tool.put("type", "function");
            ObjectNode function = tool.putObject("function");
            function.put("name", spec.name());
            function.put("description", spec.description());
            function.set("parameters", spec.schema());
        }
        return tools;
    }

    public String toolsPrompt(Bot bot, boolean small) {
        StringBuilder sb = new StringBuilder();
        for (ToolSpec spec : specs(bot, small)) {
            sb.append("- ").append(spec.name()).append(": ").append(spec.description())
                    .append(" example ").append(spec.usage()).append('\n');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ validation

    /**
     * Returns null when the arguments are usable, otherwise a short, model-readable
     * error like "write_file needs 'content'".
     */
    public String validate(String tool, JsonNode args) {
        if (tool == null || tool.isBlank()) return "tool name is missing";
        JsonNode a = args == null ? Json.object() : args;
        if (!a.isObject()) return tool + " needs a JSON object of arguments";
        // connector tools: honour their own schema's required list
        if (connectors != null && tool.contains(".")) {
            var connectorId = tool.substring(0, tool.indexOf('.'));
            if (connectors.get(connectorId).isPresent()) {
                return validateAgainstSchema(tool, a, schemaOf(tool));
            }
        }
        return switch (tool) {
            case "list_files", "finish" -> null;
            case "read_file" -> require(a, "path", tool);
            case "write_file" -> require(a, "content", tool);
            case "run_command" -> require(a, "command", tool);
            case "install_package" -> {
                String e = require(a, "ecosystem", tool);
                yield e != null ? e : require(a, "package", tool);
            }
            case "delete_file" -> require(a, "path", tool);
            case "update_plan" -> require(a, "plan", tool);
            case "rea" -> require(a, "request", tool);
            default -> "unknown tool: " + tool;
        };
    }

    private JsonNode schemaOf(String qualifiedTool) {
        if (connectors == null) return Json.object();
        int dot = qualifiedTool.indexOf('.');
        if (dot <= 0) return Json.object();
        return connectors.get(qualifiedTool.substring(0, dot))
                .flatMap(c -> c.listTools().stream()
                        .filter(t -> t.name().equals(qualifiedTool.substring(dot + 1))).findFirst())
                .map(t -> t.inputSchema()).orElse(Json.object());
    }

    private static String validateAgainstSchema(String tool, JsonNode args, JsonNode schema) {
        JsonNode required = schema.path("required");
        if (required.isArray()) {
            for (JsonNode r : required) {
                String field = r.asText();
                if (!args.hasNonNull(field) || args.path(field).asText("").isBlank()) {
                    return tool + " needs '" + field + "'";
                }
            }
        }
        return null;
    }

    private static String require(JsonNode args, String field, String tool) {
        if (!args.hasNonNull(field) || args.path(field).asText("").isBlank()) {
            return tool + " needs '" + field + "'";
        }
        return null;
    }

    // ------------------------------------------------------------------ execution

    public ToolResult execute(Bot bot, String tool, JsonNode args) {
        JsonNode a = args == null ? Json.object() : args;
        try {
            if (connectors != null && tool.contains(".")
                    && connectors.get(tool.substring(0, tool.indexOf('.'))).isPresent()) {
                return ToolResult.ok(Json.write(connectors.call(bot, tool, a)));
            }
            return switch (tool) {
                case "list_files" -> listFiles(bot, a);
                case "read_file" -> readFile(bot, a);
                case "write_file" -> writeFile(bot, a);
                case "run_command" -> runCommand(bot, a);
                case "install_package" -> installPackage(bot, a);
                case "delete_file" -> deleteFile(bot, a);
                case "update_plan" -> updatePlan(bot, a);
                case "rea" -> rea(bot, a);
                case "finish" -> ToolResult.finish(a.path("summary").asText("finished"));
                default -> ToolResult.fail("Unknown tool: " + tool);
            };
        } catch (SandboxPaths.Violation e) {
            memory.append(bot, MemoryEntry.failed("tool " + tool, a.toString(), e.getMessage(), "stay inside workspace"));
            return ToolResult.fail("Path rejected: " + e.getMessage());
        } catch (Exception e) {
            memory.append(bot, MemoryEntry.failed("tool " + tool, a.toString(),
                    e.toString(), "adjust and retry"));
            return ToolResult.fail("error: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    /**
     * Small models sometimes emit absolute paths (e.g. /tmp/x). Keep only the
     * file name so the operation stays inside the workspace instead of failing.
     */
    private static String sanitizePath(String raw) {
        String p = raw == null ? "" : raw.trim();
        if (p.startsWith("/")) {
            try {
                Path name = Path.of(p).getFileName();
                p = name == null ? "" : name.toString();
            } catch (Exception ignored) {
                p = "";
            }
        }
        return p;
    }

    private ToolResult listFiles(Bot bot, JsonNode args) throws Exception {
        Sandbox sandbox = sandboxes.get(bot);
        String pathText = sanitizePath(args.path("path").asText("."));
        Path path = SandboxPaths.resolve(sandbox.workspace(), pathText.isBlank() ? "." : pathText);
        if (!Files.exists(path)) return ToolResult.fail("No such path: " + pathText);
        if (Files.isRegularFile(path)) {
            return ToolResult.ok(relative(sandbox.workspace(), path) + "  " + Files.size(path) + " bytes");
        }
        List<String> lines = new ArrayList<>();
        try (Stream<Path> stream = Files.list(path)) {
            stream.sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .limit(250)
                    .forEach(p -> {
                        try {
                            String name = p.getFileName().toString();
                            String suffix = Files.isDirectory(p) ? "/" : "  " + Files.size(p) + "b";
                            lines.add(name + suffix);
                        } catch (IOException e) {
                            lines.add(p.getFileName().toString());
                        }
                    });
        }
        memory.append(bot, MemoryEntry.ok("list_files", relative(sandbox.workspace(), path),
                lines.size() + " entries", "choose the next file to inspect"));
        return ToolResult.ok(lines.isEmpty() ? "(empty directory)" : String.join("\n", lines));
    }

    private ToolResult readFile(Bot bot, JsonNode args) throws Exception {
        Sandbox sandbox = sandboxes.get(bot);
        String rawPath = sanitizePath(args.path("path").asText(""));
        Path path = SandboxPaths.resolve(sandbox.workspace(), rawPath);
        if (!Files.isRegularFile(path)) return ToolResult.fail("read_file: no such file: " + rawPath);
        long size = Files.size(path);
        long max = Math.max(1024, Math.min(120_000, args.path("max_bytes").asLong(60_000)));
        if (size > max) {
            String partial = readText(path, (int) max);
            memory.append(bot, MemoryEntry.ok("read_file", relative(sandbox.workspace(), path),
                    "read first " + max + " bytes of " + size, "continue"));
            return ToolResult.ok(partial + "\n…(file truncated at " + max + " bytes)");
        }
        String text = readText(path, (int) Math.min(size, 1_000_000));
        memory.append(bot, MemoryEntry.ok("read_file", relative(sandbox.workspace(), path),
                "read " + size + " bytes", "use the contents"));
        return ToolResult.ok(text);
    }

    private ToolResult writeFile(Bot bot, JsonNode args) throws Exception {
        Sandbox sandbox = sandboxes.get(bot);
        String pathText = sanitizePath(args.path("path").asText("")).trim();
        boolean defaulted = pathText.isEmpty();
        if (defaulted) pathText = "note.txt"; // small models often omit the path
        Path path = SandboxPaths.resolve(sandbox.workspace(), pathText);
        if (path.equals(sandbox.workspace())) return ToolResult.fail("Refusing to overwrite the workspace folder");
        String content = args.path("content").asText("");
        if (Files.exists(path) && Files.isRegularFile(path)) {
            // Never overwrite an existing file without asking.
            if (!approve(bot, "Overwrite file?", bot.name() + " wants to overwrite " + relative(sandbox.workspace(), path)
                    + " (" + Files.size(path) + " bytes) in its workspace.")) {
                return ToolResult.fail(relative(sandbox.workspace(), path)
                        + " already exists — choose a different file name");
            }
        }
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        long used = workspaces.workspaceSizeMb(bot);
        long addition = Math.max(1, bytes.length / (1024 * 1024));
        if (used + addition > bot.diskMb()) {
            return ToolResult.fail("Disk cap reached (" + used + " MB of " + bot.diskMb() + " MB). Delete files first.");
        }
        if (Files.isDirectory(path)) return ToolResult.fail("Path is a directory: " + pathText);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
        String rel = relative(sandbox.workspace(), path);
        memory.append(bot, MemoryEntry.ok("write_file", rel, "wrote " + bytes.length + " bytes", "verify the file"));
        return ToolResult.ok("Wrote " + bytes.length + " bytes to " + rel
                + (defaulted ? " (no path was given, so note.txt was used)" : ""));
    }

    private ToolResult runCommand(Bot bot, JsonNode args) throws Exception {
        Sandbox sandbox = sandboxes.get(bot);
        String command = args.path("command").asText("");
        if (command.isBlank()) return ToolResult.fail("run_command needs 'command'");
        int timeout = Math.max(1, Math.min(300, args.path("timeout_seconds").asInt(120)));
        ExecResult result = sandbox.shell(command, Duration.ofSeconds(timeout));
        String output = truncate(result.output(), 30_000);
        String desc = "`" + Strings.truncate(command, 120) + "` → " + result.summary();
        if (result.ok()) {
            memory.append(bot, MemoryEntry.ok("run_command", "workspace", desc, "inspect output and continue"));
        } else {
            memory.append(bot, MemoryEntry.failed("run_command", "workspace", desc, "fix the command or install a tool"));
        }
        return new ToolResult(result.ok(), output, false, result.summary());
    }

    private ToolResult installPackage(Bot bot, JsonNode args) throws Exception {
        Sandbox sandbox = sandboxes.get(bot);
        String ecosystem = args.path("ecosystem").asText("").toLowerCase();
        String pkg = args.path("package").asText("");
        long estimate = args.path("estimated_mb").asLong(0);
        if (!pkg.matches("[A-Za-z0-9@._/+:-]{1,140}")) return ToolResult.fail("Package name contains unsafe characters");
        if (!sandbox.networkEnabled()) {
            return ToolResult.fail("Network is off for this bot. Enable it in bot settings before installing.");
        }
        List<String> argv;
        switch (ecosystem) {
            case "pip", "python" -> argv = List.of("python3", "-m", "pip", "install", "--user",
                    "--break-system-packages", pkg);
            case "npm", "node" -> argv = List.of("npm", "install", "-g", "--prefix", "/home/bot/.local", pkg);
            case "cargo", "rust" -> argv = List.of("cargo", "install", "--root", "/home/bot/.local", pkg);
            default -> {
                return ToolResult.fail("Unsupported ecosystem (use pip, npm or cargo). System packages stay read-only.");
            }
        }
        if (estimate > 500) {
            if (!approve(bot, "Large install", bot.name() + " wants to install " + pkg
                    + " (~" + estimate + " MB) inside its sandbox.")) {
                return ToolResult.fail("Install declined by the user");
            }
        }
        ExecResult result = sandbox.exec(argv, Map.of(), Duration.ofMinutes(15));
        String output = truncate(result.output(), 20_000);
        if (result.ok()) {
            memory.append(bot, MemoryEntry.ok("install " + ecosystem, pkg, "installed inside bot sandbox", "use the new tool"));
            return ToolResult.ok("Installed " + pkg + " inside the bot sandbox.\n" + output);
        }
        memory.append(bot, MemoryEntry.failed("install " + ecosystem, pkg, output, "try another ecosystem or ask the user"));
        return new ToolResult(false, "Install failed.\n" + output, false, "install failed");
    }

    private ToolResult deleteFile(Bot bot, JsonNode args) throws Exception {
        Sandbox sandbox = sandboxes.get(bot);
        Path path = SandboxPaths.resolve(sandbox.workspace(), sanitizePath(args.path("path").asText("")));
        if (path.equals(sandbox.workspace())) return ToolResult.fail("Refusing to delete the workspace");
        if (!Files.isRegularFile(path)) return ToolResult.fail("Not a file");
        String rel = relative(sandbox.workspace(), path);
        if (!approve(bot, "Delete file", bot.name() + " wants to delete " + rel + " in its workspace.")) {
            return ToolResult.fail("Delete declined by the user");
        }
        Files.delete(path);
        memory.append(bot, MemoryEntry.ok("delete_file", rel, "deleted", "continue"));
        return ToolResult.ok("Deleted " + rel);
    }

    private ToolResult updatePlan(Bot bot, JsonNode args) {
        String plan = args.path("plan").asText("");
        if (plan.isBlank()) return ToolResult.fail("update_plan needs 'plan'");
        workspaces.updatePlan(bot, plan);
        memory.append(bot, MemoryEntry.ok("update_plan", "agents.md", "plan updated", "follow the new plan"));
        return ToolResult.ok("Plan saved to agents.md");
    }

    private ToolResult rea(Bot bot, JsonNode args) throws BuilderException {
        if (!builder.available()) {
            return ToolResult.fail("REA is not installed. Set NOVA_REA or use run_command/write_file instead.");
        }
        String request = args.path("request").asText("");
        if (request.isBlank()) return ToolResult.fail("rea needs 'request'");
        if (!approve(bot, "Run REA", bot.name() + " wants to run the REA builder:\n\n" + Strings.truncate(request, 1200))) {
            return ToolResult.fail("REA declined by the user");
        }
        Sandbox sandbox = sandboxes.get(bot);
        Builder.Result result = builder.build(bot, sandbox, request);
        memory.append(bot, MemoryEntry.ok("rea", result.artifactPath(), "REA finished", "review the generated files"));
        return new ToolResult(result.ok(), result.output(), false, "REA finished");
    }

    private boolean approve(Bot bot, String title, String detail) {
        if (bot.autoApprove()) return true;
        return approvals.approve(title, detail);
    }

    private static String readText(Path path, int max) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            byte[] bytes = in.readNBytes(max);
            for (byte b : bytes) {
                if (b == 0) return "(binary file; not shown)";
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static String relative(Path root, Path path) {
        try {
            return root.relativize(path).toString();
        } catch (Exception e) {
            return path.getFileName().toString();
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "\n…(truncated)";
    }
}
