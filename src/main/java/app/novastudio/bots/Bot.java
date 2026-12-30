package app.novastudio.bots;

import app.novastudio.util.Strings;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A named teammate with its own workspace, model, limits and connector grants. */
public record Bot(
        String id,
        String name,
        String slug,
        String color,
        String role,
        String model,
        List<String> fallbackChain,
        List<String> connectors,
        int cpuPercent,
        int ramMb,
        int diskMb,
        boolean networkEnabled,
        boolean autoApprove,
        int maxSteps,
        Instant createdAt
) {
    public Bot {
        if (id == null || id.isBlank()) id = UUID.randomUUID().toString();
        if (name == null || name.isBlank()) name = "New Bot";
        if (slug == null || slug.isBlank()) slug = Strings.slugify(name);
        if (color == null || color.isBlank()) color = "#8B7CFF";
        if (role == null) role = "";
        if (model == null || model.isBlank()) model = "qwen2.5:0.5b";
        if (fallbackChain == null) fallbackChain = List.of();
        if (connectors == null) connectors = List.of();
        if (cpuPercent <= 0) cpuPercent = 70;
        if (ramMb <= 0) ramMb = 1024;
        if (diskMb <= 0) diskMb = 2048;
        if (maxSteps <= 0) maxSteps = 10;
        if (createdAt == null) createdAt = Instant.now();
        id = id.trim();
        name = name.trim();
        color = color.trim();
    }

    public static Bot create(String name, String role, String color, String model) {
        String n = (name == null || name.isBlank()) ? "Nova" : name.trim();
        return new Bot(UUID.randomUUID().toString(), n, Strings.slugify(n), color, role, model,
                List.of(), List.of(), 70, 1024, 2048, true, false, 10, Instant.now());
    }

    public Bot withName(String newName) {
        return new Bot(id, newName, Strings.slugify(newName), color, role, model, fallbackChain,
                connectors, cpuPercent, ramMb, diskMb, networkEnabled, autoApprove, maxSteps, createdAt);
    }

    public Bot withSlug(String newSlug) {
        return new Bot(id, name, newSlug, color, role, model, fallbackChain, connectors,
                cpuPercent, ramMb, diskMb, networkEnabled, autoApprove, maxSteps, createdAt);
    }

    public Bot withModel(String newModel) {
        return new Bot(id, name, slug, color, role, newModel, fallbackChain, connectors,
                cpuPercent, ramMb, diskMb, networkEnabled, autoApprove, maxSteps, createdAt);
    }

    public Bot withFallback(List<String> chain) {
        return new Bot(id, name, slug, color, role, model, List.copyOf(chain), connectors,
                cpuPercent, ramMb, diskMb, networkEnabled, autoApprove, maxSteps, createdAt);
    }

    public Bot withConnectors(List<String> granted) {
        return new Bot(id, name, slug, color, role, model, fallbackChain, List.copyOf(granted),
                cpuPercent, ramMb, diskMb, networkEnabled, autoApprove, maxSteps, createdAt);
    }

    public String shortModel() {
        String m = model == null ? "" : model;
        if (m.startsWith("ollama:")) m = m.substring(7);
        if (m.startsWith("openai:")) m = m.substring(7) + " · remote";
        if (m.startsWith("nvidia:")) m = m.substring(7) + " · NVIDIA";
        if (m.startsWith("google:")) m = m.substring(7) + " · Google";
        return m;
    }
}
