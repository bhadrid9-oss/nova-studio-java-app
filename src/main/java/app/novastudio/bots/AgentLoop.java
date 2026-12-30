package app.novastudio.bots;

import app.novastudio.fallback.FallbackChain;
import app.novastudio.memory.MemoryEntry;
import app.novastudio.memory.MemoryWriter;
import app.novastudio.models.ChatChunk;
import app.novastudio.models.ChatMessage;
import app.novastudio.models.ChatRequest;
import app.novastudio.models.ModelCatalog;
import app.novastudio.models.ModelManager;
import app.novastudio.models.ProviderException;
import app.novastudio.models.ProviderFactory;
import app.novastudio.util.AppSettings;
import app.novastudio.util.Json;
import app.novastudio.util.Strings;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Agent loop built on Ollama's native tools parameter. Each turn the model may
 * answer with text and/or one tool call; tool results go back as role "tool"
 * messages. Arguments are validated before execution, loops are blocked, and
 * every request ends with a visible reply.
 */
public final class AgentLoop {
    private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);
    private static final Pattern PARAMS = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*b", Pattern.CASE_INSENSITIVE);
    /** Models at or below this size get the minimal tool set and short prompt. */
    private static final double SMALL_MODEL_PARAMS_B = 2.0;
    private static final int MAX_FAILURES = 2;

    private final BotWorkspace workspaces;
    private final MemoryWriter memory;
    private final ToolRegistry tools;
    private final ProviderFactory providers;
    private final ModelManager modelManager;
    private final AppSettings settings;
    private final ModelCatalog catalog;

    public AgentLoop(BotWorkspace workspaces, MemoryWriter memory, ToolRegistry tools,
                     ProviderFactory providers, ModelManager modelManager, AppSettings settings,
                     ModelCatalog catalog) {
        this.workspaces = workspaces;
        this.memory = memory;
        this.tools = tools;
        this.providers = providers;
        this.modelManager = modelManager;
        this.settings = settings;
        this.catalog = catalog;
    }

    public boolean isSmallModel(Bot bot) {
        String tag = bot.model();
        if (tag.startsWith("ollama:")) tag = tag.substring(7);
        else if (tag.startsWith("local:")) tag = tag.substring(6);
        final String cleanTag = tag;
        double params = catalog.find(cleanTag).map(m -> m.paramsB()).orElseGet(() -> guessParams(cleanTag));
        return params <= SMALL_MODEL_PARAMS_B;
    }

    private static double guessParams(String tag) {
        Matcher m = PARAMS.matcher(tag.toLowerCase());
        double best = 99;
        while (m.find()) {
            try {
                best = Math.min(best, Double.parseDouble(m.group(1)));
            } catch (NumberFormatException ignored) {}
        }
        return best;
    }

    public void run(Bot bot, String userText, List<ChatMessage> history,
                    AgentListener listener, AtomicBoolean stop) {
        workspaces.ensure(bot);
        int maxSteps = Math.max(1, Math.min(30, bot.maxSteps()));
        boolean small = isSmallModel(bot);
        log.info("agent start bot={} model={} small={} maxSteps={}", bot.slug(), bot.model(), small, maxSteps);
        memory.append(bot, MemoryEntry.ok("session start", "agents.md",
                "task: " + Strings.truncate(userText, 300), "plan the first step"));

        List<ToolRegistry.ToolSpec> specs = tools.specs(bot, small);
        ArrayNode toolsJson = ToolRegistry.toolsJson(specs);
        String system = systemPrompt(bot, specs, small);

        List<ChatMessage> messages = new ArrayList<>();
        messages.add(ChatMessage.system(system));
        messages.addAll(HistoryCompactor.compact(history, 6000, 6));
        messages.add(ChatMessage.user(userText));

        int failures = 0;
        boolean planUsed = false;
        String lastCallKey = null;
        StringBuilder assistantText = new StringBuilder();

        // Small models are unreliable at choosing tools, so on the first step we
        // steer them: force the intended file tool, or "none" for small talk.
        String forcedTool = small ? forcedToolFor(userText) : null;

        try {
            for (int step = 1; step <= maxSteps; step++) {
                if (stop.get()) { finishStopped(bot, listener, assistantText); return; }
                listener.onStep(step, maxSteps);
                listener.onStatus("Thinking (step " + step + "/" + maxSteps + ")");

                JsonNode toolChoice = null;
                if (small && step == 1) {
                    if (forcedTool != null) toolChoice = forceTool(forcedTool);
                    else if (isSmallTalk(userText)) toolChoice = noneChoice();
                    log.info("agent small-model step 1 tool_choice={}", toolChoice);
                }
                Response response = callModel(bot, messages, toolsJson, toolChoice, small, listener, stop);
                if (stop.get()) { finishStopped(bot, listener, assistantText); return; }

                // Small models sometimes write the tool call as plain text; recover it.
                if (response.toolCalls.isEmpty() && !response.text.isBlank()) {
                    JsonNode parsed = parseToolCallFromText(response.text);
                    if (parsed != null) {
                        log.info("agent parsed tool call from text bot={} step={} call={}", bot.slug(), step, parsed);
                        response = new Response(response.text, List.of(parsed));
                    }
                }

                // Log the raw model response, tool arguments and any error.
                log.info("agent raw response bot={} step={} content={} tool_calls={}",
                        bot.slug(), step,
                        response.text.length() > 400 ? response.text.substring(0, 400) + "…" : response.text,
                        response.toolCalls);
                if (!response.text.isBlank()) {
                    assistantText.append(response.text).append('\n');
                    listener.onAssistant(response.text);
                }
                messages.add(ChatMessage.assistantWithTools(response.text, response.toolCalls));

                if (response.toolCalls.isEmpty()) {
                    String reply = response.text.isBlank()
                            ? "(the model returned an empty reply — nothing to do)"
                            : response.text;
                    if (response.text.isBlank()) listener.onAssistant(reply);
                    memory.append(bot, MemoryEntry.ok("assistant reply", "chat",
                            Strings.truncate(reply, 400), "done"));
                    listener.onDone("replied");
                    return;
                }

                JsonNode call = response.toolCalls.getFirst();
                String toolName = call.path("function").path("name").asText("");
                JsonNode args = call.path("function").path("arguments");
                // OpenAI-format providers send arguments as a JSON-encoded string.
                if (args.isTextual()) {
                    JsonNode parsed = Json.treeOrNull(args.asText());
                    args = parsed != null && parsed.isObject() ? parsed : Json.object();
                } else if (!args.isObject()) {
                    args = Json.object();
                }
                String callKey = toolName + " " + args.toString();
                log.info("agent tool call bot={} step={} tool={} args={}", bot.slug(), step, toolName, args);
                listener.onToolCall(toolName, args);

                if ("finish".equals(toolName)) {
                    String summary = args.path("summary").asText(response.text.isBlank() ? "done" : response.text);
                    if (!summary.isBlank()) { assistantText.append(summary).append('\n'); listener.onAssistant(summary); }
                    memory.append(bot, MemoryEntry.ok("session end", "agents.md",
                            Strings.truncate(summary, 400), "done"));
                    listener.onDone("finished");
                    return;
                }

                // ---- loop guards and validation --------------------------------
                String guardError = null;
                if (callKey.equals(lastCallKey)) {
                    guardError = toolName + " was already called with these exact arguments. "
                            + "Do something different, or call finish.";
                } else if ("update_plan".equals(toolName) && planUsed) {
                    guardError = "update_plan was already used for this request. Do not call it again.";
                } else {
                    String validationError = tools.validate(toolName, args);
                    if (validationError != null) {
                        guardError = "Invalid arguments: " + validationError
                                + ". Retry with a complete call, e.g. " + toolName + " " + ToolRegistry.usageFor(toolName);
                    }
                }

                if (guardError != null) {
                    failures++;
                    log.warn("agent guard bot={} step={} error={}", bot.slug(), step, guardError);
                    listener.onToolResult(toolName, false, "ERROR: " + guardError);
                    messages.add(ChatMessage.toolResult(toolName, "ERROR: " + guardError));
                    memory.append(bot, MemoryEntry.failed("tool " + toolName, args.toString(), guardError, "fix arguments or finish"));
                    if (failures >= MAX_FAILURES) {
                        stopWithExplanation(bot, listener, assistantText,
                                "I stopped after " + failures + " failed attempts (" + guardError + "). "
                                        + "Ask me again with a simpler instruction.");
                        return;
                    }
                    lastCallKey = callKey;
                    continue;
                }

                if ("update_plan".equals(toolName)) planUsed = true;
                lastCallKey = callKey;

                ToolResult result = tools.execute(bot, toolName, args);
                String output = result.output() == null ? "" : result.output();
                log.info("agent tool result bot={} step={} tool={} ok={} output={}", bot.slug(), step, toolName,
                        result.ok(), output.length() > 600 ? output.substring(0, 600) + "…" : output);
                listener.onToolResult(toolName, result.ok(), result.ok() ? output : "ERROR: " + output);
                messages.add(ChatMessage.toolResult(toolName,
                        (result.ok() ? "OK:\n" : "ERROR: ") + Strings.truncate(output, 6000)));

                if (!result.ok()) {
                    failures++;
                    memory.append(bot, MemoryEntry.failed("tool " + toolName, args.toString(),
                            Strings.truncate(output, 300), "fix and retry"));
                    if (failures >= MAX_FAILURES) {
                        stopWithExplanation(bot, listener, assistantText,
                                "I stopped after " + failures + " failed attempts. Last error from " + toolName
                                        + ": " + Strings.truncate(output, 300));
                        return;
                    }
                }
                if (result.stop()) { listener.onDone("finished"); return; }
            }
            // Step limit reached: still end with a visible reply.
            String explanation = "I reached the step limit (" + maxSteps + ") without finishing. "
                    + "Here is what I said so far: " + Strings.truncate(assistantText.toString().trim(), 500);
            listener.onAssistant(explanation);
            memory.append(bot, MemoryEntry.failed("step limit", "agents.md", explanation, "continue with a new instruction"));
            listener.onDone("step limit");
        } catch (ProviderException e) {
            if (e.kind() == ProviderException.FailureKind.CANCELLED) {
                finishStopped(bot, listener, assistantText);
            } else {
                fail(bot, listener, e.getMessage());
            }
        } catch (Exception e) {
            log.error("Agent loop failed", e);
            fail(bot, listener, e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private record Response(String text, List<JsonNode> toolCalls) {}

    private Response callModel(Bot bot, List<ChatMessage> messages, ArrayNode toolsJson, JsonNode toolChoice,
                               boolean small, AgentListener listener, AtomicBoolean stop) throws ProviderException {
        FallbackChain chain = FallbackChain.forBot(bot, settings.defaultModel());
        StringBuilder text = new StringBuilder();
        List<JsonNode> toolCalls = new ArrayList<>();
        List<JsonNode> toolList = new ArrayList<>();
        toolsJson.forEach(toolList::add);
        // Small models need greedy, short decoding; bigger models get the usual sampling.
        Map<String, Object> options = small
                ? Map.of("temperature", 0.0, "num_predict", 256, "repeat_penalty", 1.3)
                : Map.of("temperature", 0.2, "num_predict", 500, "top_p", 0.9);
        ChatRequest request = new ChatRequest(chain.primary().model(), List.copyOf(messages), null,
                        options, settings.idleUnloadMinutes() + "m")
                .withTools(toolList)
                .withToolChoice(toolChoice);

        FallbackChain.stream(chain, target -> providers.fromSpec(target.spec()), request,
                chunk -> {
                    if (chunk.hasContent()) text.append(chunk.content());
                    if (chunk.hasThinking()) listener.onThinking(chunk.thinking());
                    if (chunk.hasToolCalls()) toolCalls.addAll(chunk.toolCalls());
                },
                event -> {
                    listener.onSwitch(event.message());
                    memory.logSwitch(bot, event.from().displayName(), event.to().displayName(),
                            event.reason().kind().name());
                    if (event.to().isLocal()) {
                        try {
                            modelManager.activate(bot.id(), event.to().model());
                        } catch (ProviderException e) {
                            log.warn("Could not preload fallback {}: {}", event.to().model(), e.getMessage());
                        }
                    }
                },
                stop::get);
        modelManager.touch();
        return new Response(text.toString(), toolCalls);
    }

    private String systemPrompt(Bot bot, List<ToolRegistry.ToolSpec> specs, boolean small) {
        String charter = Strings.truncate(workspaces.readAgents(bot), small ? 600 : 2800);
        String mem = Strings.truncate(memory.tail(bot, 40), small ? 500 : 2200);
        if (small) {
            // Tuned against qwen2.5:0.5b: this exact wording makes it call the
            // forced tool reliably; examples live in the tool descriptions.
            return ("You are a tool-using assistant. File paths are RELATIVE, e.g. note.txt; never absolute. "
                    + "If the user does not name a file, use note.txt. For greetings or chat, reply with short text and NO tool call. "
                    + "For file tasks, call exactly one tool. When done, call finish with the answer in summary. "
                    + "Tools: list_files(path), read_file(path), write_file(path,content), finish(summary)."
                    // NOTE: no memory tail — tiny models just echo it instead of acting.
                    + (charter.isBlank() ? "" : "\nCharter: " + charter));
        }
        String toolList = tools.toolsPrompt(bot, false);
        return """
                You are %s, a teammate running on a local model.
                You may answer with text and/or call ONE tool per turn using the provided tools.
                After each tool result, take the next step. When done, call finish with the final answer in "summary".
                Never invent file contents. Stay in the workspace. Risky actions are confirmed by the app.
                Never repeat the same tool call with the same arguments.

                Tools:
                %s
                Charter (agents.md):
                %s

                Recent memory:
                %s
                """.formatted(bot.name(), toolList, charter, mem);
    }

    // ------------------------------------------------------------------ small-model steering

    /**
     * Heuristic intent detection used to force tool_choice on the first step of
     * small-model requests. Returns null for small talk / anything unclear.
     */
    static String forcedToolFor(String userText) {
        String t = userText == null ? "" : userText.toLowerCase();
        if (t.matches(".*(write|create|save|make|put).*(file|note|txt|text).*")
                || t.contains("write a file") || t.contains("write to")) return "write_file";
        if (t.matches(".*(read|open|show|cat|view).*(file|note|txt).*") || t.contains("read ")) return "read_file";
        if (t.contains("list") && (t.contains("file") || t.contains("folder") || t.contains("dir"))) return "list_files";
        return null;
    }

    /** Pure greetings/thanks get tool_choice "none" so the model answers with plain text. */
    static boolean isSmallTalk(String userText) {
        String t = userText == null ? "" : userText.toLowerCase().trim();
        if (t.length() > 40) return false;
        return t.matches("^(hi+|hello+|hey+|yo|hiya|sup|thanks|thank you|thankyou|bye+|goodbye|good morning|"
                + "good afternoon|good evening|how are you|how's it going|hows it going|ok|okay|cool|nice|morning|evening)[!?. ]*$");
    }

    /** Ollama tool_choice that forces one function: {"type":"function","function":{"name":...}}. */
    private static JsonNode forceTool(String name) {
        ObjectNode choice = Json.object();
        choice.put("type", "function");
        ObjectNode function = choice.putObject("function");
        function.put("name", name);
        return choice;
    }

    /** tool_choice "none": the model must answer with plain text (small talk). */
    private static JsonNode noneChoice() {
        return com.fasterxml.jackson.databind.node.TextNode.valueOf("none");
    }

    /**
     * Safety net for tiny models that write the tool call as plain text instead
     * of a native tool_calls entry, e.g. {"name":"write_file","arguments":{...}}
     * or {"function":{"name":"read_file","arguments":{...}}}.
     */
    static JsonNode parseToolCallFromText(String text) {
        int start = text.indexOf('{');
        while (start >= 0) {
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            for (int i = start; i < text.length(); i++) {
                char c = text.charAt(i);
                if (escaped) { escaped = false; continue; }
                if (c == '\\' && inString) { escaped = true; continue; }
                if (c == '"') { inString = !inString; continue; }
                if (inString) continue;
                if (c == '{') depth++;
                else if (c == '}') {
                    depth--;
                    if (depth == 0) {
                        JsonNode node = Json.treeOrNull(text.substring(start, i + 1));
                        JsonNode call = normalizeCall(node);
                        if (call != null) return call;
                        break;
                    }
                }
            }
            start = text.indexOf('{', start + 1);
        }
        return null;
    }

    private static JsonNode normalizeCall(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        JsonNode nameNode = node.path("name");
        JsonNode argsNode = node.path("arguments");
        JsonNode fn = node.path("function");
        if (!nameNode.isTextual() && fn.isObject()) {
            nameNode = fn.path("name");
            argsNode = fn.path("arguments");
        }
        if (!nameNode.isTextual() || nameNode.asText().isBlank()) return null;
        String name = nameNode.asText();
        if (!ToolRegistry.SMALL_TOOLS.contains(name) && !ToolRegistry.builtinSpecs().stream().anyMatch(s -> s.name().equals(name))) {
            return null;
        }
        ObjectNode call = Json.object();
        ObjectNode function = call.putObject("function");
        function.put("name", name);
        function.set("arguments", argsNode.isObject() ? argsNode : Json.object());
        return call;
    }

    private void stopWithExplanation(Bot bot, AgentListener listener, StringBuilder assistantText, String explanation) {
        listener.onAssistant(explanation);
        memory.append(bot, MemoryEntry.failed("agent stopped", "chat", explanation, "simplify the instruction"));
        listener.onDone("stopped after failures");
    }

    private void fail(Bot bot, AgentListener listener, String message) {
        memory.append(bot, MemoryEntry.failed("session error", "chat", message, "retry or change the model"));
        listener.onError(message);
    }

    private void finishStopped(Bot bot, AgentListener listener, StringBuilder assistantText) {
        if (assistantText.toString().isBlank()) listener.onAssistant("(stopped before any reply)");
        memory.append(bot, MemoryEntry.ok("session stopped", "chat", "stopped by user", "resume when asked"));
        listener.onDone("stopped");
    }
}
