package app.novastudio.models;

import app.novastudio.util.ProcessRunner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * CPU-first hardware probe using files the Linux kernel already exposes.
 * No third-party native dependency, so it is safe on an 8 GB 2015 laptop.
 */
public final class HardwareDetector {
    private static final Logger log = LoggerFactory.getLogger(HardwareDetector.class);

    private HardwareDetector() {}

    public static HardwareInfo detect() {
        long total = 0;
        long available = 0;
        String cpuModel = "";
        int cores = Runtime.getRuntime().availableProcessors();
        double load1 = 0;
        double load5 = 0;
        try {
            for (String line : Files.readAllLines(Path.of("/proc/meminfo"))) {
                if (line.startsWith("MemTotal:")) total = kb(line);
                else if (line.startsWith("MemAvailable:")) available = kb(line);
            }
        } catch (Exception e) {
            log.debug("Cannot read /proc/meminfo", e);
        }
        try {
            for (String line : Files.readAllLines(Path.of("/proc/cpuinfo"))) {
                if (cpuModel.isEmpty() && line.startsWith("model name")) {
                    int idx = line.indexOf(':');
                    if (idx > 0) cpuModel = line.substring(idx + 1).trim();
                }
            }
        } catch (Exception e) {
            log.debug("Cannot read /proc/cpuinfo", e);
        }
        try {
            String[] load = Files.readString(Path.of("/proc/loadavg")).trim().split("\\s+");
            if (load.length > 1) {
                load1 = Double.parseDouble(load[0]);
                load5 = Double.parseDouble(load[1]);
            }
        } catch (Exception ignored) {}
        if (total == 0) {
            total = Math.max(1024, Runtime.getRuntime().maxMemory() / (1024 * 1024));
            available = total / 2;
        }
        if (available == 0) available = Math.max(256, total / 4);

        String gpu = detectGpu();
        long vram = detectVramMb();
        if (cpuModel.isBlank()) cpuModel = "Unknown CPU";
        return new HardwareInfo(total, available, cores, cpuModel, gpu, vram, load1, load5);
    }

    private static long kb(String line) {
        String[] parts = line.replace("kB", "").trim().split("\\s+");
        return parts.length >= 2 ? Long.parseLong(parts[1]) / 1024 : 0;
    }

    private static String detectGpu() {
        try {
            if (ProcessRunner.onPath("lspci")) {
                ProcessRunner.Result r = ProcessRunner.run(List.of("lspci"), null, Map.of(), Duration.ofSeconds(4));
                if (r.ok()) {
                    Optional<String> line = r.stdout().lines()
                            .filter(l -> l.contains("VGA compatible controller") || l.contains("3D controller") || l.contains("Display controller"))
                            .findFirst();
                    if (line.isPresent()) {
                        String value = line.get();
                        int idx = value.indexOf(':');
                        if (idx > 0 && idx + 1 < value.length()) value = value.substring(idx + 1);
                        return value.replaceAll("\\(rev.*\\)", "").trim();
                    }
                }
            }
        } catch (Exception e) {
            log.debug("lspci probe failed", e);
        }
        return "none";
    }

    private static long detectVramMb() {
        long best = 0;
        try {
            Path drm = Path.of("/sys/class/drm");
            if (Files.isDirectory(drm)) {
                try (var stream = Files.list(drm)) {
                    for (Path card : stream.filter(p -> p.getFileName().toString().matches("card\\d+")).toList()) {
                        Path vram = card.resolve("device/mem_info_vram_total");
                        if (Files.isReadable(vram)) {
                            long bytes = Long.parseLong(Files.readString(vram).trim());
                            best = Math.max(best, bytes / (1024 * 1024));
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return best;
    }
}
