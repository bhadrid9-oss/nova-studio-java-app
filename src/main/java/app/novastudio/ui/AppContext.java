package app.novastudio.ui;

import app.novastudio.bots.AgentLoop;
import app.novastudio.bots.AssistantService;
import app.novastudio.bots.BotStore;
import app.novastudio.bots.BotWorkspace;
import app.novastudio.bots.ToolRegistry;
import app.novastudio.connectors.ConnectorRegistry;
import app.novastudio.memory.MemoryWriter;
import app.novastudio.models.HardwareDetector;
import app.novastudio.models.HardwareInfo;
import app.novastudio.models.HttpOllamaApi;
import app.novastudio.models.ModelCatalog;
import app.novastudio.models.ModelManager;
import app.novastudio.models.OllamaApi;
import app.novastudio.models.ProviderFactory;
import app.novastudio.sandbox.SandboxManager;
import app.novastudio.util.AppPaths;
import app.novastudio.util.AppSettings;
import app.novastudio.util.Database;
import app.novastudio.util.SecretException;
import app.novastudio.util.SecretStore;
import app.novastudio.util.SecretStoreFactory;
import app.novastudio.util.SettingsStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Composition root. Every service is created once, on the JavaFX thread, and
 * shared by the views. Background work is always pushed onto virtual threads by
 * the services themselves.
 */
public final class AppContext implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(AppContext.class);

    private final AppPaths paths;
    private final Database database;
    private final SettingsStore settingsStore;
    private final AppSettings settings;
    private final SecretStore secrets;
    private final OllamaApi ollama;
    private final ProviderFactory providers;
    private final ModelCatalog catalog;
    private final ModelManager modelManager;
    private final BotStore bots;
    private final BotWorkspace workspaces;
    private final MemoryWriter memory;
    private final SandboxManager sandboxes;
    private final ConnectorRegistry connectors;
    private final ToolRegistry tools;
    private final AgentLoop agentLoop;
    private final AssistantService assistant;
    private final HardwareInfo hardware;

    private AppContext(AppPaths paths, Database database, SettingsStore settingsStore,
                       AppSettings settings, SecretStore secrets, OllamaApi ollama,
                       ProviderFactory providers, ModelCatalog catalog, ModelManager modelManager,
                       BotStore bots, BotWorkspace workspaces, MemoryWriter memory,
                       SandboxManager sandboxes, ConnectorRegistry connectors, ToolRegistry tools,
                       AgentLoop agentLoop, AssistantService assistant, HardwareInfo hardware) {
        this.paths = paths;
        this.database = database;
        this.settingsStore = settingsStore;
        this.settings = settings;
        this.secrets = secrets;
        this.ollama = ollama;
        this.providers = providers;
        this.catalog = catalog;
        this.modelManager = modelManager;
        this.bots = bots;
        this.workspaces = workspaces;
        this.memory = memory;
        this.sandboxes = sandboxes;
        this.connectors = connectors;
        this.tools = tools;
        this.agentLoop = agentLoop;
        this.assistant = assistant;
        this.hardware = hardware;
    }

    public static AppContext boot() {
        AppPaths paths = AppPaths.createDefault().ensure();
        Database database = new Database(paths.db());
        SettingsStore settingsStore = new SettingsStore(database);
        AppSettings settings = new AppSettings(settingsStore);
        SecretStore secrets = SecretStoreFactory.create(paths, AppContext::passphrase);

        OllamaApi ollama = new HttpOllamaApi(settings.normalizedOllamaUrl());
        ProviderFactory providers = new ProviderFactory(ollama, settings, secrets);
        ModelCatalog catalog = new ModelCatalog(paths.catalog());
        catalog.load();
        ModelManager modelManager = new ModelManager(ollama, settings);
        modelManager.startIdleWatcher();

        BotStore bots = new BotStore(database);
        BotWorkspace workspaces = new BotWorkspace(paths);
        MemoryWriter memory = new MemoryWriter(workspaces);
        SandboxManager sandboxes = new SandboxManager(paths, settings);
        ConnectorRegistry connectors = new ConnectorRegistry(paths, settings, secrets, sandboxes, memory);
        ToolRegistry tools = new ToolRegistry(workspaces, sandboxes, memory, connectors, settings);
        AgentLoop agentLoop = new AgentLoop(workspaces, memory, tools, providers, modelManager, settings, catalog);
        AssistantService assistant = new AssistantService(bots, workspaces, memory, agentLoop,
                providers, modelManager, settings);
        HardwareInfo hardware = HardwareDetector.detect();

        log.info("Nova Studio booted at {} · {}", paths.root(), hardware.summary());
        return new AppContext(paths, database, settingsStore, settings, secrets, ollama, providers,
                catalog, modelManager, bots, workspaces, memory, sandboxes, connectors, tools,
                agentLoop, assistant, hardware);
    }

    private static char[] passphrase() throws SecretException {
        String env = System.getenv("NOVA_PASSPHRASE");
        if (env != null && !env.isBlank()) return env.toCharArray();
        throw new SecretException("libsecret is unavailable. Set NOVA_PASSPHRASE to use the "
                + "encrypted secret file, or install secret-tool.");
    }

    public AppPaths paths() { return paths; }
    public Database database() { return database; }
    public SettingsStore settingsStore() { return settingsStore; }
    public AppSettings settings() { return settings; }
    public SecretStore secrets() { return secrets; }
    public OllamaApi ollama() { return ollama; }
    public ProviderFactory providers() { return providers; }
    public ModelCatalog catalog() { return catalog; }
    public ModelManager modelManager() { return modelManager; }
    public BotStore bots() { return bots; }
    public BotWorkspace workspaces() { return workspaces; }
    public MemoryWriter memory() { return memory; }
    public SandboxManager sandboxes() { return sandboxes; }
    public ConnectorRegistry connectors() { return connectors; }
    public ToolRegistry tools() { return tools; }
    public AgentLoop agentLoop() { return agentLoop; }
    public AssistantService assistant() { return assistant; }
    public HardwareInfo hardware() { return hardware; }

    public void setApprovals(app.novastudio.connectors.ApprovalService approvals) {
        tools.setApprovalService(approvals);
        connectors.setApprovalService(approvals);
    }

    @Override
    public void close() {
        try { assistant.stopAll(); } catch (Exception e) { log.debug("stopAll failed", e); }
        try { connectors.close(); } catch (Exception e) { log.debug("connector close failed", e); }
        try { sandboxes.close(); } catch (Exception e) { log.debug("sandbox close failed", e); }
        try { modelManager.shutdown(); } catch (Exception e) { log.debug("model shutdown failed", e); }
        try { database.close(); } catch (Exception e) { log.debug("database close failed", e); }
    }
}
