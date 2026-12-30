package app.novastudio.sandbox;

import app.novastudio.util.ProcessRunner;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Best-effort per-bot resource caps through the user systemd manager.
 * If cgroups are unavailable the sandbox still runs and reports the fallback.
 */
public record ResourceLimiter(int cpuPercent, int ramMb) {
    private static volatile Boolean usable;

    public static boolean cgroupsUsable() {
        Boolean cached = usable;
        if (cached != null) return cached;
        synchronized (ResourceLimiter.class) {
            if (usable != null) return usable;
            if (!ProcessRunner.onPath("systemd-run") || "1".equals(System.getenv("NOVA_NO_CGROUPS"))) {
                usable = false;
                return false;
            }
            ProcessRunner.Result r = ProcessRunner.run(
                    List.of("systemd-run", "--user", "--scope", "--quiet", "true"),
                    null, Map.of(), Duration.ofSeconds(4));
            usable = r.ok();
            return usable;
        }
    }

    public List<String> prefix() {
        if (!cgroupsUsable()) return List.of();
        List<String> cmd = new ArrayList<>(List.of(
                "systemd-run", "--user", "--scope", "--quiet", "--collect",
                "-p", "CPUQuota=" + Math.max(5, Math.min(100, cpuPercent)) + "%",
                "-p", "MemoryMax=" + Math.max(128, ramMb) + "M",
                "-p", "MemorySwapMax=0",
                "-p", "TasksMax=256",
                "--"));
        return cmd;
    }

    public String describe() {
        if (!cgroupsUsable()) return "no cgroup caps (systemd user scope unavailable)";
        return "CPU " + cpuPercent + "% · RAM " + ramMb + " MB (user slice)";
    }
}
