package app.novastudio.bots;

import app.novastudio.memory.MemoryEntry;
import app.novastudio.memory.MemoryWriter;
import app.novastudio.fallback.FallbackChain;
import app.novastudio.models.ChatMessage;
import app.novastudio.models.ChatRequest;
import app.novastudio.models.ModelManager;
import app.novastudio.models.ProviderException;
import app.novastudio.models.ProviderFactory;
import app.novastudio.util.AppSettings;
import app.novastudio.util.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Runs one job per bot on a virtual thread; all UI callbacks are delivered on
 * the caller's listener, which the UI marshals with Platform.runLater.
 */
public final class AssistantService {
    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);

    public enum BotStatus { IDLE, THINKING, BUILDING }

    public record StatusChange(String botId, BotStatus status, String detail) {}

    private static final class State {
        BotStatus status = BotStatus.IDLE;
        AtomicBoolean stop = new AtomicBoolean(false);
        Thread thread;
        String detail = "idle";
    }

    private final BotStore store;
    private final BotWorkspace workspaces;
    private final MemoryWriter memory;
    private final AgentLoop agentLoop;
    private final ProviderFactory providers;
    private final ModelManager models;
    private final AppSettings settings;
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private volatile Consumer<StatusChange> statusListener = change -> {};

    public AssistantService(BotStore store, BotWorkspace workspaces, MemoryWriter memory,
                            AgentLoop agentLoop, ProviderFactory providers,
                            ModelManager models, AppSettings settings) {
        this.store = store;
        this.workspaces = workspaces;
        this.memory = memory;
        this.agentLoop = agentLoop;
        this.providers = providers;
        this.models = models;
        this.settings = settings;
    }

    public void setStatusListener(Consumer<StatusChange> listener) {
        if (listener != null) this.statusListener = listener;
    }

    public BotStatus status(String botId) {
        State s = states.get(botId);
        return s == null ? BotStatus.IDLE : s.status;
    }

    public String statusDetail(String botId) {
        State s = states.get(botId);
        return s == null ? "idle" : s.detail;
    }

    public boolean isBusy(String botId) {
        State s = states.get(botId);
        return s != null && (s.status != BotStatus.IDLE);
    }

    public void startAgent(Bot bot, String userText, AgentListener ui) {
        if (!begin(bot, ui)) return;
        List<ChatMessage> history = store.recentMessages(bot.id(), 14);
        store.appendMessage(bot.id(), ChatMessage.user(userText));
        State state = states.get(bot.id());
        AgentListener wrapped = wrap(bot, ui, state);
        state.thread = Thread.ofVirtual().name("agent-" + bot.slug()).start(() -> {
            try {
                prepareModel(bot);
                agentLoop.run(bot, userText, history, wrapped, state.stop);
            } catch (ProviderException e) {
                memory.append(bot, MemoryEntry.failed("model load", bot.model(), e.getMessage(), "install or switch model"));
                wrapped.onError(e.getMessage());
            } catch (Exception e) {
                log.error("Agent run failed for {}", bot.slug(), e);
                wrapped.onError(e.getMessage() == null ? e.toString() : e.getMessage());
            } finally {
                end(bot);
            }
        });
    }

    public void startPlainChat(Bot bot, String userText, AgentListener ui) {
        if (!begin(bot, ui)) return;
        List<ChatMessage> history = store.recentMessages(bot.id(), 14);
        store.appendMessage(bot.id(), ChatMessage.user(userText));
        State state = states.get(bot.id());
        AgentListener wrapped = wrap(bot, ui, state);
        state.thread = Thread.ofVirtual().name("chat-" + bot.slug()).start(() -> {
            StringBuilder answer = new StringBuilder();
            try {
                prepareModel(bot);
                FallbackChain chain = FallbackChain.forBot(bot, settings.defaultModel());
                List<ChatMessage> messages = new ArrayList<>();
                messages.add(ChatMessage.system(plainSystemPrompt(bot)));
                messages.addAll(HistoryCompactor.compact(history, 5000, 6));
                messages.add(ChatMessage.user(userText));
                ChatRequest request = new ChatRequest(chain.primary().model(), messages, null,
                        Map.of("temperature", 0.7, "num_predict", 700),
                        settings.idleUnloadMinutes() + "m");
                FallbackChain.stream(chain, target -> providers.fromSpec(target.spec()), request,
                        chunk -> {
                            if (chunk.hasContent()) {
                                answer.append(chunk.content());
                                wrapped.onToken(chunk.content());
                            }
                        },
                        event -> {
                            wrapped.onSwitch(event.message());
                            memory.logSwitch(bot, event.from().displayName(), event.to().displayName(),
                                    event.reason().kind().name());
                            if (event.to().isLocal()) {
                                try {
                                    models.activate(bot.id(), event.to().model());
                                } catch (ProviderException e) {
                                    log.warn("Fallback preload failed: {}", e.getMessage());
                                }
                            }
                        },
                        state.stop::get);
                models.touch();
                if (!answer.isEmpty()) store.appendMessage(bot.id(), ChatMessage.assistant(answer.toString()));
                wrapped.onDone("replied");
            } catch (ProviderException e) {
                if (e.kind() == ProviderException.FailureKind.CANCELLED) {
                    if (!answer.isEmpty()) store.appendMessage(bot.id(), ChatMessage.assistant(answer + "\n\n_(stopped)_"));
                    wrapped.onDone("stopped");
                } else {
                    memory.append(bot, MemoryEntry.failed("chat", "model", e.getMessage(), "switch model or retry"));
                    wrapped.onError(e.getMessage());
                }
            } catch (Exception e) {
                wrapped.onError(e.getMessage() == null ? e.toString() : e.getMessage());
            } finally {
                end(bot);
            }
        });
    }

    public void stop(String botId) {
        State state = states.get(botId);
        if (state == null) return;
        state.stop.set(true);
        if (state.thread != null) state.thread.interrupt();
        setStatus(botId, BotStatus.IDLE, "stopped");
    }

    /** Stop every running job, used when the window closes. */
    public void stopAll() {
        for (var entry : states.entrySet()) {
            State state = entry.getValue();
            state.stop.set(true);
            if (state.thread != null) state.thread.interrupt();
        }
    }

    private boolean begin(Bot bot, AgentListener ui) {
        State state = states.computeIfAbsent(bot.id(), id -> new State());
        synchronized (state) {
            if (state.status != BotStatus.IDLE) {
                ui.onError("This bot is still working. Press Stop first.");
                return false;
            }
            state.status = BotStatus.THINKING;
            state.detail = "thinking";
            state.stop.set(false);
        }
        notifyStatus(bot.id(), BotStatus.THINKING, "thinking");
        return true;
    }

    private void end(Bot bot) {
        State state = states.get(bot.id());
        if (state == null) return;
        state.status = BotStatus.IDLE;
        state.detail = "idle";
        notifyStatus(bot.id(), BotStatus.IDLE, "idle");
    }

    private AgentListener wrap(Bot bot, AgentListener ui, State state) {
        return new AgentListener() {
            @Override public void onStatus(String status) {
                state.detail = status;
                notifyStatus(bot.id(), state.status, status);
                ui.onStatus(status);
            }
            @Override public void onToken(String token) { ui.onToken(token); }
            @Override public void onThinking(String token) { ui.onThinking(token); }
            @Override public void onAssistant(String text) {
                store.appendMessage(bot.id(), ChatMessage.assistant(text));
                ui.onAssistant(text);
            }
            @Override public void onToolCall(String tool, com.fasterxml.jackson.databind.JsonNode args) {
                state.status = BotStatus.BUILDING;
                state.detail = tool;
                notifyStatus(bot.id(), BotStatus.BUILDING, tool);
                ui.onToolCall(tool, args);
            }
            @Override public void onToolResult(String tool, boolean ok, String output) {
                state.status = BotStatus.THINKING;
                state.detail = ok ? "thinking" : "tool failed";
                notifyStatus(bot.id(), BotStatus.THINKING, state.detail);
                ui.onToolResult(tool, ok, output);
            }
            @Override public void onSwitch(String message) { ui.onSwitch(message); }
            @Override public void onStep(int step, int maxSteps) { ui.onStep(step, maxSteps); }
            @Override public void onDone(String reason) { ui.onDone(reason); }
            @Override public void onError(String message) { ui.onError(message); }
        };
    }

    private void prepareModel(Bot bot) throws ProviderException {
        FallbackChain chain = FallbackChain.forBot(bot, settings.defaultModel());
        var primary = chain.primary();
        if (primary.isLocal()) {
            models.activate(bot.id(), primary.model());
        } else {
            models.unloadNow();
        }
    }

    private String plainSystemPrompt(Bot bot) {
        String charter = Strings.truncate(workspaces.readAgents(bot), 2200);
        String mem = Strings.truncate(memory.tail(bot, 30), 1800);
        return "You are " + bot.name() + ", a concise, helpful teammate. "
                + "Chat mode cannot run tools; suggest Agent mode for actions.\n\n"
                + "Charter:\n" + charter + "\n\nRecent memory:\n" + mem;
    }

    private void setStatus(String botId, BotStatus status, String detail) {
        State state = states.computeIfAbsent(botId, id -> new State());
        state.status = status;
        state.detail = detail;
        notifyStatus(botId, status, detail);
    }

    private void notifyStatus(String botId, BotStatus status, String detail) {
        try {
            statusListener.accept(new StatusChange(botId, status, detail));
        } catch (Exception e) {
            log.debug("Status listener failed", e);
        }
    }
}
