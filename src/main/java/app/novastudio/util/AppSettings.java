package app.novastudio.util;

import java.util.Locale;

/** Typed view over the settings key-value table. */
public final class AppSettings {
    public static final String OLLAMA_URL = "ollama.url";
    public static final String THEME = "ui.theme";
    public static final String WELCOME_SHOWN = "app.welcomeShown";
    public static final String IDLE_UNLOAD_MINUTES = "models.idleUnloadMinutes";
    public static final String AUTO_APPROVE = "bots.autoApproveDefault";
    public static final String SANDBOX_ENABLED = "sandbox.enabled";
    public static final String SANDBOX_KIND = "sandbox.kind";
    public static final String OPENAI_BASE_URL = "openai.baseUrl";
    public static final String OPENAI_MODEL = "openai.model";
    public static final String OPENAI_KEY = "openai.apiKey";
    public static final String NVIDIA_BASE_URL = "nvidia.baseUrl";
    public static final String NVIDIA_KEY = "nvidia.apiKey";
    public static final String GOOGLE_BASE_URL = "google.baseUrl";
    public static final String GOOGLE_KEY = "google.apiKey";
    public static final String GMAIL_CLIENT_ID = "gmail.clientId";
    public static final String GMAIL_CLIENT_SECRET = "gmail.clientSecret";
    public static final String DEFAULT_MODEL = "models.default";
    public static final String DEFAULT_MAX_STEPS = "agents.maxSteps";
    public static final String LAST_BOT = "ui.lastBot";

    private final SettingsStore store;

    public AppSettings(SettingsStore store) { this.store = store; }

    public SettingsStore raw() { return store; }

    public String ollamaUrl() { return store.get(OLLAMA_URL, "http://localhost:11434"); }
    public void setOllamaUrl(String v) { store.put(OLLAMA_URL, v); }

    public String theme() { return store.get(THEME, "dark"); }
    public void setTheme(String v) { store.put(THEME, v); }

    public boolean darkTheme() { return !"light".equalsIgnoreCase(theme()); }

    public boolean welcomeShown() { return bool(WELCOME_SHOWN, false); }
    public void setWelcomeShown(boolean v) { store.put(WELCOME_SHOWN, Boolean.toString(v)); }

    public int idleUnloadMinutes() { return integer(IDLE_UNLOAD_MINUTES, 10); }
    public void setIdleUnloadMinutes(int v) { store.put(IDLE_UNLOAD_MINUTES, Integer.toString(Math.max(1, v))); }

    public boolean autoApproveDefault() { return bool(AUTO_APPROVE, false); }
    public void setAutoApproveDefault(boolean v) { store.put(AUTO_APPROVE, Boolean.toString(v)); }

    public boolean sandboxEnabled() { return bool(SANDBOX_ENABLED, true); }
    public void setSandboxEnabled(boolean v) { store.put(SANDBOX_ENABLED, Boolean.toString(v)); }

    public String sandboxKind() { return store.get(SANDBOX_KIND, "auto"); }
    public void setSandboxKind(String v) { store.put(SANDBOX_KIND, v); }

    public String openAiBaseUrl() { return store.get(OPENAI_BASE_URL, "https://api.openai.com/v1"); }
    public void setOpenAiBaseUrl(String v) { store.put(OPENAI_BASE_URL, v); }

    public String openAiModel() { return store.get(OPENAI_MODEL, ""); }
    public void setOpenAiModel(String v) { store.put(OPENAI_MODEL, v); }

    /** NVIDIA hosted NIM (build.nvidia.com) OpenAI-compatible endpoint. */
    public String nvidiaBaseUrl() { return store.get(NVIDIA_BASE_URL, "https://integrate.api.nvidia.com/v1"); }
    public void setNvidiaBaseUrl(String v) { store.put(NVIDIA_BASE_URL, v); }

    /** Google Gemini (aistudio.google.com) OpenAI-compatible endpoint. */
    public String googleBaseUrl() { return store.get(GOOGLE_BASE_URL, "https://generativelanguage.googleapis.com/v1beta/openai"); }
    public void setGoogleBaseUrl(String v) { store.put(GOOGLE_BASE_URL, v); }

    public String gmailClientId() { return store.get(GMAIL_CLIENT_ID, ""); }
    public void setGmailClientId(String v) { store.put(GMAIL_CLIENT_ID, v); }

    public String defaultModel() { return store.get(DEFAULT_MODEL, "qwen2.5:0.5b"); }
    public void setDefaultModel(String v) { store.put(DEFAULT_MODEL, v); }

    public int defaultMaxSteps() { return integer(DEFAULT_MAX_STEPS, 10); }
    public void setDefaultMaxSteps(int v) { store.put(DEFAULT_MAX_STEPS, Integer.toString(v)); }

    public String lastBot() { return store.get(LAST_BOT, ""); }
    public void setLastBot(String v) { store.put(LAST_BOT, v); }

    private boolean bool(String key, boolean fallback) {
        return Boolean.parseBoolean(store.get(key, Boolean.toString(fallback)));
    }

    private int integer(String key, int fallback) {
        try {
            return Integer.parseInt(store.get(key, Integer.toString(fallback)).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public String normalizedOllamaUrl() {
        String url = ollamaUrl().trim();
        if (url.isEmpty()) url = "http://localhost:11434";
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "http://" + url;
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        return url.toLowerCase(Locale.ROOT).startsWith("http") ? url : "http://localhost:11434";
    }
}
