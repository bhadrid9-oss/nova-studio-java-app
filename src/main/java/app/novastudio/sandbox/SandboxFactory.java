package app.novastudio.sandbox;

import app.novastudio.bots.Bot;
import app.novastudio.bots.BotWorkspace;
import app.novastudio.util.AppPaths;
import app.novastudio.util.AppSettings;

import java.util.List;

public final class SandboxFactory {
    private SandboxFactory() {}

    public static Sandbox create(Bot bot, AppPaths paths, AppSettings settings) {
        BotWorkspace workspace = new BotWorkspace(paths);
        workspace.ensure(bot);
        ResourceLimiter limits = new ResourceLimiter(bot.cpuPercent(), bot.ramMb());
        boolean network = bot.networkEnabled();

        if (!settings.sandboxEnabled()) {
            return new LocalSandbox(workspace.workspace(bot), workspace.home(bot), network, limits);
        }
        String kind = settings.sandboxKind() == null ? "auto" : settings.sandboxKind().toLowerCase();
        return switch (kind) {
            case "bwrap" -> new BwrapSandbox(bot.id(), workspace.workspace(bot), workspace.home(bot), network, limits, List.of());
            case "podman" -> new PodmanSandbox(bot.id(), workspace.workspace(bot), workspace.home(bot), network, limits);
            case "local" -> new LocalSandbox(workspace.workspace(bot), workspace.home(bot), network, limits);
            default -> {
                if (BwrapSandbox.available()) {
                    yield new BwrapSandbox(bot.id(), workspace.workspace(bot), workspace.home(bot), network, limits, List.of());
                } else if (PodmanSandbox.available()) {
                    yield new PodmanSandbox(bot.id(), workspace.workspace(bot), workspace.home(bot), network, limits);
                }
                yield new LocalSandbox(workspace.workspace(bot), workspace.home(bot), network, limits);
            }
        };
    }

    public static String availabilitySummary() {
        if (BwrapSandbox.available()) return "bubblewrap available (recommended)";
        if (PodmanSandbox.available()) return "podman image available";
        return "no sandbox found — install bubblewrap";
    }
}
