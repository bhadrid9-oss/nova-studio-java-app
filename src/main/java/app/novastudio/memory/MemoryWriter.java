package app.novastudio.memory;

import app.novastudio.bots.Bot;
import app.novastudio.bots.BotWorkspace;
import app.novastudio.util.Strings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Append-only memory.md writer. There is intentionally no method that rewrites
 * or truncates the log; the agent's history must remain trustworthy.
 */
public final class MemoryWriter {
    private static final Logger log = LoggerFactory.getLogger(MemoryWriter.class);
    private static final int TAIL_BYTES = 48 * 1024;

    private final BotWorkspace workspace;

    public MemoryWriter(BotWorkspace workspace) { this.workspace = workspace; }

    public synchronized void append(Bot bot, MemoryEntry entry) {
        Path file = workspace.memoryFile(bot);
        try {
            Files.createDirectories(file.getParent());
            String block = format(entry);
            try (FileChannel channel = FileChannel.open(file,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
                ByteBuffer buffer = ByteBuffer.wrap(block.getBytes(StandardCharsets.UTF_8));
                while (buffer.hasRemaining()) channel.write(buffer);
            }
        } catch (IOException e) {
            log.error("Cannot append to {}", file, e);
        }
    }

    public synchronized void logSwitch(Bot bot, String from, String to, String reason) {
        append(bot, new MemoryEntry(java.time.Instant.now(), "model switch",
                "fallback chain", from + " → " + to, reason == null ? "none" : reason,
                "continue the same task with " + to));
    }

    /** Tail of the log, bounded by bytes so huge memories do not stall a session. */
    public synchronized String tail(Bot bot, int lines) {
        Path file = workspace.memoryFile(bot);
        if (!Files.exists(file)) return "";
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long size = channel.size();
            long start = Math.max(0, size - TAIL_BYTES);
            ByteBuffer buffer = ByteBuffer.allocate((int) (size - start));
            channel.position(start);
            while (buffer.hasRemaining() && channel.read(buffer) > 0) { /* fill */ }
            String text = new String(buffer.array(), 0, buffer.position(), StandardCharsets.UTF_8);
            if (start > 0) {
                int firstNewline = text.indexOf('\n');
                if (firstNewline > 0) text = text.substring(firstNewline + 1);
                text = "…(earlier entries omitted)…\n" + text;
            }
            return Strings.lastLines(text, Math.max(1, lines));
        } catch (IOException e) {
            log.warn("Cannot read memory for {}", bot.slug(), e);
            return "";
        }
    }

    public synchronized String readAll(Bot bot) {
        try {
            return workspace.readMemory(bot);
        } catch (Exception e) {
            return "";
        }
    }

    private static String format(MemoryEntry entry) {
        return """

                ## %s
                - action: %s
                - path/project: %s
                - result: %s
                - errors: %s
                - next step: %s
                """.formatted(
                Strings.stamp(entry.timestamp() == null ? java.time.Instant.now() : entry.timestamp()),
                clean(entry.action(), 200),
                clean(entry.path(), 300),
                clean(entry.result(), 700),
                clean(entry.errors(), 500),
                clean(entry.nextStep(), 500));
    }

    private static String clean(String value, int max) {
        if (value == null || value.isBlank()) return "none";
        String oneLine = value.replaceAll("[\\r\\n\\t]+", " / ").replaceAll("\\s{2,}", " ").trim();
        return Strings.truncate(oneLine, max);
    }
}
