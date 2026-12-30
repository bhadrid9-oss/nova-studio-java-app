package app.novastudio.fallback;

public record ModelTarget(String spec, String displayName) {
    private static final java.util.List<String> PROVIDER_PREFIXES =
            java.util.List.of("ollama:", "local:", "openai:", "remote:", "nvidia:", "google:");

    public static ModelTarget parse(String raw, String fallbackDisplay) {
        String s = raw == null ? "" : raw.trim();
        if (s.isBlank()) s = "ollama:qwen2.5:0.5b";
        // A bare Ollama tag also contains a colon ("llama3.2:3b"), so only a
        // known provider prefix counts as a provider. Everything else is local.
        if (PROVIDER_PREFIXES.stream().noneMatch(s::startsWith)) s = "ollama:" + s;
        String display = fallbackDisplay;
        if (display == null || display.isBlank()) {
            display = s.startsWith("ollama:") ? s.substring(7)
                    : s.startsWith("openai:") ? s.substring(7) + " · remote"
                    : s.startsWith("nvidia:") ? s.substring(7) + " · NVIDIA"
                    : s.startsWith("google:") ? s.substring(7) + " · Google" : s;
        }
        return new ModelTarget(s, display);
    }

    public String providerKind() {
        int idx = spec.indexOf(':');
        return idx > 0 ? spec.substring(0, idx) : "ollama";
    }

    public String model() {
        int idx = spec.indexOf(':');
        return idx > 0 ? spec.substring(idx + 1) : spec;
    }

    public boolean isLocal() { return "ollama".equals(providerKind()) || "local".equals(providerKind()); }
}
