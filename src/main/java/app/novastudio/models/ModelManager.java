package app.novastudio.models;

import app.novastudio.util.AppSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Owns the single "hot" Ollama model. Switching bots unloads the previous model
 * first, and an idle watcher unloads after a configurable quiet period.
 */
public final class ModelManager {
    private static final Logger log = LoggerFactory.getLogger(ModelManager.class);

    private final OllamaApi api;
    private final AppSettings settings;
    private final Object lock = new Object();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ollama-idle-watcher");
        t.setDaemon(true);
        return t;
    });

    private String activeModel;
    private String activeBotId;
    private Instant lastActivity = Instant.now();
    private volatile BiConsumer<String, String> onIdleUnload = (bot, model) -> {};

    public ModelManager(OllamaApi api, AppSettings settings) {
        this.api = api;
        this.settings = settings;
    }

    public void startIdleWatcher() {
        scheduler.scheduleAtFixedRate(this::checkIdle, 60, 60, TimeUnit.SECONDS);
    }

    public void setOnIdleUnload(BiConsumer<String, String> listener) {
        if (listener != null) this.onIdleUnload = listener;
    }

    public List<ModelInfo> installed() throws ProviderException {
        return api.tags();
    }

    public void pull(String model, Consumer<PullProgress> progress, BooleanSupplier cancelled) throws ProviderException {
        api.pull(model, progress, cancelled);
    }

    public void delete(String model) throws ProviderException {
        synchronized (lock) {
            api.delete(model);
            if (model.equals(activeModel)) {
                activeModel = null;
                activeBotId = null;
            }
        }
    }

    /** Load the requested model, unloading any other hot model first. */
    public void activate(String botId, String model) throws ProviderException {
        synchronized (lock) {
            touch();
            if (model == null || model.isBlank()) {
                throw new ProviderException(ProviderException.FailureKind.MODEL_MISSING, "No model selected");
            }
            if (model.equals(activeModel)) {
                activeBotId = botId;
                return;
            }
            String previous = activeModel;
            if (previous != null && !previous.equals(model)) {
                try {
                    api.unload(previous);
                    log.info("Unloaded {} before loading {}", previous, model);
                } catch (ProviderException e) {
                    log.warn("Could not unload {}: {}", previous, e.getMessage());
                }
                activeModel = null;
                activeBotId = null;
            }
            api.load(model, settings.idleUnloadMinutes() + "m");
            activeModel = model;
            activeBotId = botId;
            lastActivity = Instant.now();
            log.info("Loaded {} for bot {}", model, botId);
        }
    }

    public void touch() { lastActivity = Instant.now(); }

    public String activeModel() {
        synchronized (lock) { return activeModel; }
    }

    public String activeBotId() {
        synchronized (lock) { return activeBotId; }
    }

    public void unloadNow() {
        synchronized (lock) {
            if (activeModel == null) return;
            String model = activeModel;
            String bot = activeBotId;
            activeModel = null;
            activeBotId = null;
            try {
                api.unload(model);
                onIdleUnload.accept(bot, model);
                log.info("Unloaded {}", model);
            } catch (ProviderException e) {
                log.warn("Could not unload {}: {}", model, e.getMessage());
            }
        }
    }

    private void checkIdle() {
        synchronized (lock) {
            if (activeModel == null) return;
            long idleMinutes = settings.idleUnloadMinutes();
            if (Instant.now().isAfter(lastActivity.plusSeconds(idleMinutes * 60L))) {
                String model = activeModel;
                String bot = activeBotId;
                activeModel = null;
                activeBotId = null;
                try {
                    api.unload(model);
                    onIdleUnload.accept(bot, model);
                    log.info("Idle-unloaded {} after {} minutes", model, idleMinutes);
                } catch (ProviderException e) {
                    log.warn("Idle unload failed: {}", e.getMessage());
                }
            }
        }
    }

    public void shutdown() {
        scheduler.shutdownNow();
        unloadNow();
    }
}
