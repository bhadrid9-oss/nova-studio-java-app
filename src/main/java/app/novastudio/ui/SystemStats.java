package app.novastudio.ui;

import app.novastudio.models.HardwareDetector;

import java.nio.file.Files;
import java.nio.file.Path;

/** Lightweight live metrics for the top bar (no background services). */
public final class SystemStats {
    public record Snapshot(long totalMb, long availableMb, double load1, double cpuPercent) {
        public long usedMb() { return Math.max(0, totalMb - availableMb); }
        public long usedPercent() {
            return totalMb <= 0 ? 0 : Math.round(usedMb() * 100.0 / totalMb);
        }
        public long cpuPercentRounded() { return Math.round(cpuPercent); }
    }

    private SystemStats() {}

    public static Snapshot read() {
        long total = 0;
        long available = 0;
        try {
            for (String line : Files.readAllLines(Path.of("/proc/meminfo"))) {
                if (line.startsWith("MemTotal:")) total = kb(line);
                else if (line.startsWith("MemAvailable:")) available = kb(line);
            }
        } catch (Exception ignored) {}
        if (total == 0) total = Math.max(1024, Runtime.getRuntime().maxMemory() / (1024 * 1024));
        if (available == 0) available = total / 4;
        double load = 0;
        try {
            String[] parts = Files.readString(Path.of("/proc/loadavg")).trim().split("\\s+");
            if (parts.length > 0) load = Double.parseDouble(parts[0]);
        } catch (Exception ignored) {}
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        double cpu = Math.max(0, Math.min(100, load / cores * 100.0));
        return new Snapshot(total, available, load, cpu);
    }

    public static String hardwareSummary() { return HardwareDetector.detect().summary(); }

    private static long kb(String line) {
        String[] parts = line.replace("kB", "").trim().split("\\s+");
        return parts.length >= 2 ? Long.parseLong(parts[1]) / 1024 : 0;
    }
}
