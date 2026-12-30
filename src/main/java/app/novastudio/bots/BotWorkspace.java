package app.novastudio.bots;

import app.novastudio.util.AppPaths;
import app.novastudio.util.Strings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Each bot owns ~/NovaStudio/bots/&lt;slug&gt;/ with a charter (agents.md), an
 * append-only log (memory.md), a workspace mounted at /work in the sandbox,
 * a private home, and config.toml.
 */
public final class BotWorkspace {
    private final AppPaths paths;

    public BotWorkspace(AppPaths paths) { this.paths = paths; }

    public Path dir(Bot bot) { return paths.bot(bot.slug()); }
    public Path workspace(Bot bot) { return dir(bot).resolve("workspace"); }
    public Path home(Bot bot) { return dir(bot).resolve("home"); }
    public Path agentsFile(Bot bot) { return dir(bot).resolve("agents.md"); }
    public Path memoryFile(Bot bot) { return dir(bot).resolve("memory.md"); }
    public Path configFile(Bot bot) { return dir(bot).resolve("config.toml"); }

    public Path ensure(Bot bot) {
        try {
            Files.createDirectories(workspace(bot));
            Files.createDirectories(home(bot));
            if (Files.notExists(agentsFile(bot))) writeAgents(bot, defaultAgents(bot));
            if (Files.notExists(memoryFile(bot))) {
                Files.writeString(memoryFile(bot),
                        "# Memory — " + bot.name() + "\n\n"
                                + "Append-only log of actions, files and results. "
                                + "Newest entries are at the bottom; the agent reads the tail each session.\n");
            }
            if (Files.notExists(configFile(bot))) writeConfig(bot);
            return dir(bot);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create workspace for " + bot.name(), e);
        }
    }

    public String readAgents(Bot bot) {
        try {
            ensure(bot);
            return Files.readString(agentsFile(bot));
        } catch (IOException e) {
            return defaultAgents(bot);
        }
    }

    public void writeAgents(Bot bot, String content) {
        try {
            Files.createDirectories(dir(bot));
            Files.writeString(agentsFile(bot), content == null ? defaultAgents(bot) : content);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot write agents.md", e);
        }
    }

    /** Replace only the plan section, preserving the rest of the charter. */
    public void updatePlan(Bot bot, String plan) {
        String current = readAgents(bot);
        String marker = "## Plan";
        int idx = current.indexOf(marker);
        String head = idx >= 0 ? current.substring(0, idx + marker.length()) : current + "\n\n" + marker;
        String updated = head + "\n\n" + Strings.nullToEmpty(plan).trim() + "\n";
        writeAgents(bot, updated);
    }

    public String readMemory(Bot bot) {
        try {
            ensure(bot);
            return Files.readString(memoryFile(bot));
        } catch (IOException e) {
            return "";
        }
    }

    public void writeConfig(Bot bot) {
        String toml = """
                [bot]
                name = "%s"
                slug = "%s"
                role = "%s"
                model = "%s"

                [limits]
                cpu_percent = %d
                ram_mb = %d
                disk_mb = %d
                network = %s

                [connectors]
                enabled = [%s]
                """.formatted(tomlString(bot.name()), tomlString(bot.slug()), tomlString(bot.role()),
                tomlString(bot.model()), bot.cpuPercent(), bot.ramMb(), bot.diskMb(), bot.networkEnabled(),
                bot.connectors().stream().map(c -> "\"" + tomlString(c) + "\"").reduce((a, b) -> a + ", " + b).orElse(""));
        try {
            Files.createDirectories(dir(bot));
            Files.writeString(configFile(bot), toml);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot write config.toml", e);
        }
    }

    public long workspaceSizeMb(Bot bot) {
        Path root = workspace(bot);
        if (!Files.exists(root)) return 0;
        try (Stream<Path> stream = Files.walk(root, 24)) {
            long bytes = stream.filter(Files::isRegularFile).mapToLong(p -> {
                try { return Files.size(p); } catch (IOException e) { return 0; }
            }).sum();
            return bytes / (1024 * 1024);
        } catch (IOException e) {
            return 0;
        }
    }

    /** Move a deleted bot's folder to trash instead of destroying user work. */
    public Path archive(Bot bot) {
        Path source = dir(bot);
        try {
            if (!Files.exists(source)) return null;
            Path trash = paths.root().resolve("trash");
            Files.createDirectories(trash);
            Path target = trash.resolve(bot.slug() + "-" + Strings.fileStamp(Instant.now()));
            Files.move(source, target);
            return target;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot archive " + source, e);
        }
    }

    public void deletePermanently(Bot bot) {
        Path source = dir(bot);
        if (!Files.exists(source)) return;
        try (Stream<Path> stream = Files.walk(source)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException e) {
            throw new IllegalStateException("Cannot delete " + source, e);
        }
    }

    public static String defaultAgents(Bot bot) {
        String mission = (bot.role() == null || bot.role().isBlank())
                ? "Be a careful, useful teammate. Understand the goal, make a short plan, then execute one step at a time."
                : bot.role().trim();
        return """
                # %s — Agent Charter

                ## Mission
                %s

                ## Goals
                1. Turn the mission into small, verifiable steps.
                2. Keep all work inside this bot's workspace unless a folder is explicitly granted.
                3. Leave the workspace in a state the user can inspect and trust.
                4. Record what happened and what comes next in memory.md.

                ## Rules
                - Read this file and the tail of memory.md before acting.
                - Prefer small commands and small files; this machine has limited RAM.
                - Ask before sending mail, deleting files, or installing anything over 500 MB.
                - Never claim success without checking the result.
                - Write every action to memory.md, including errors.
                - Only use tools that are listed in the tool schema.

                ## Plan
                <!-- The agent may rewrite this section. Everything above it is the charter. -->
                1. Inspect the workspace and memory tail.
                2. State the next concrete step.
                3. Execute, observe, and log.

                ## Notes
                Created %s. Model: %s.
                """.formatted(bot.name(), mission, Strings.stamp(bot.createdAt()), bot.model());
    }

    private static String tomlString(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", " ").replace("\n", " ");
    }
}
