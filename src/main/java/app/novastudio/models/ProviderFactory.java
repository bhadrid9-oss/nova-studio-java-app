package app.novastudio.models;

import app.novastudio.util.AppSettings;
import app.novastudio.util.SecretException;
import app.novastudio.util.SecretStore;

import java.util.Optional;

/** Resolves model specs ("ollama:tag", "openai:model") to providers. */
public final class ProviderFactory {
    private final OllamaApi ollama;
    private final AppSettings settings;
    private final SecretStore secrets;

    public ProviderFactory(OllamaApi ollama, AppSettings settings, SecretStore secrets) {
        this.ollama = ollama;
        this.settings = settings;
        this.secrets = secrets;
    }

    /**
     * Normalizes an Ollama model name by stripping the "ollama:" prefix if present.
     * Ollama API expects just the model name (e.g., "llama3.2:3b"), not "ollama:llama3.2:3b".
     */
    public static String normalizeOllamaModel(String model) {
        if (model == null || model.isBlank()) return model;
        String s = model.trim();
        return s.startsWith("ollama:") ? s.substring("ollama:".length()) : s;
    }

    public ModelProvider fromSpec(String spec) throws ProviderException {
        if (spec == null || spec.isBlank()) {
            throw new ProviderException(ProviderException.FailureKind.MODEL_MISSING, "Empty model spec");
        }
        String s = spec.trim();
        int idx = s.indexOf(':');
        String kind = idx > 0 ? s.substring(0, idx) : "ollama";
        String model = idx > 0 ? s.substring(idx + 1) : s;
        if (model.isBlank()) throw new ProviderException(ProviderException.FailureKind.MODEL_MISSING, "Empty model name");
        return switch (kind) {
            case "ollama", "local" -> new OllamaProvider(ollama, normalizeOllamaModel(model));
            case "openai", "remote" -> new OpenAiCompatibleProvider(
                    settings.openAiBaseUrl(), model, this::openAiKey, "openai", "remote");
            case "nvidia" -> new OpenAiCompatibleProvider(
                    settings.nvidiaBaseUrl(), model, this::nvidiaKey, "nvidia", "NVIDIA NIM");
            case "google" -> new OpenAiCompatibleProvider(
                    settings.googleBaseUrl(), model, this::googleKey, "google", "Google Gemini");
            default -> throw new ProviderException(ProviderException.FailureKind.MODEL_MISSING,
                    "Unknown provider in spec: " + spec);
        };
    }

    public OllamaApi ollama() { return ollama; }

    public String openAiKey() {
        return secretOrEmpty(AppSettings.OPENAI_KEY);
    }

    /** NVIDIA API key (nvapi-…) from the secret store; empty when not configured. */
    public String nvidiaKey() {
        return secretOrEmpty(AppSettings.NVIDIA_KEY);
    }

    /** Google AI Studio API key (AIza-…) from the secret store; empty when not configured. */
    public String googleKey() {
        return secretOrEmpty(AppSettings.GOOGLE_KEY);
    }

    private String secretOrEmpty(String key) {
        try {
            Optional<String> v = secrets.get(key);
            return v.orElse("");
        } catch (SecretException e) {
            return "";
        }
    }

    public static String ollamaSpec(String model) { return "ollama:" + normalizeOllamaModel(model); }

    public static String displaySpec(String spec) {
        if (spec == null) return "";
        if (spec.startsWith("ollama:")) return spec.substring("ollama:".length());
        if (spec.startsWith("openai:")) return spec.substring("openai:".length()) + " · remote";
        if (spec.startsWith("nvidia:")) return spec.substring("nvidia:".length()) + " · NVIDIA";
        if (spec.startsWith("google:")) return spec.substring("google:".length()) + " · Google";
        if (spec.startsWith("local:")) return spec.substring("local:".length());
        return spec;
    }
}
