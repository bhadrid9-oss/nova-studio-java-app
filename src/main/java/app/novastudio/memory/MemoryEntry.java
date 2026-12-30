package app.novastudio.memory;

import java.time.Instant;

public record MemoryEntry(
        Instant timestamp,
        String action,
        String path,
        String result,
        String errors,
        String nextStep
) {
    public static MemoryEntry ok(String action, String path, String result, String nextStep) {
        return new MemoryEntry(Instant.now(), action, path, result, "none", nextStep);
    }

    public static MemoryEntry failed(String action, String path, String errors, String nextStep) {
        return new MemoryEntry(Instant.now(), action, path, "failed", errors, nextStep);
    }
}
