package app.novastudio.sandbox;

import app.novastudio.bots.Bot;
import app.novastudio.util.AppPaths;
import app.novastudio.util.AppSettings;

import java.util.HashMap;
import java.util.Map;

/** One live sandbox per bot; rebuilt when its isolation-relevant config changes. */
public final class SandboxManager implements AutoCloseable {
    private record Entry(Sandbox sandbox, String fingerprint) {}

    private final AppPaths paths;
    private final AppSettings settings;
    private final Map<String, Entry> sandboxes = new HashMap<>();

    public SandboxManager(AppPaths paths, AppSettings settings) {
        this.paths = paths;
        this.settings = settings;
    }

    public synchronized Sandbox get(Bot bot) {
        String fingerprint = bot.id() + "|" + bot.networkEnabled() + "|" + bot.cpuPercent() + "|"
                + bot.ramMb() + "|" + bot.slug() + "|" + settings.sandboxEnabled() + "|" + settings.sandboxKind();
        Entry existing = sandboxes.get(bot.id());
        if (existing != null && existing.fingerprint().equals(fingerprint)) return existing.sandbox();
        if (existing != null) existing.sandbox().close();
        Sandbox sandbox = SandboxFactory.create(bot, paths, settings);
        sandboxes.put(bot.id(), new Entry(sandbox, fingerprint));
        return sandbox;
    }

    public synchronized void closeFor(String botId) {
        Entry entry = sandboxes.remove(botId);
        if (entry != null) entry.sandbox().close();
    }

    @Override
    public synchronized void close() {
        sandboxes.values().forEach(e -> e.sandbox().close());
        sandboxes.clear();
    }
}
