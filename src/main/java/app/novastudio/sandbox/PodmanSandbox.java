package app.novastudio.sandbox;

import app.novastudio.util.ProcessRunner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Rootless Podman fallback when bubblewrap is missing. Uses a local image only. */
public final class PodmanSandbox implements Sandbox {
    public static final String IMAGE = "docker.io/library/archlinux:latest";
    private static volatile Boolean available;

    private final String id;
    private final Path workspace;
    private final Path home;
    private final boolean network;
    private final ResourceLimiter limits;

    public PodmanSandbox(String id, Path workspace, Path home, boolean network, ResourceLimiter limits) {
        this.id = id;
        this.workspace = workspace;
        this.home = home;
        this.network = network;
        this.limits = limits;
    }

    public static boolean available() {
        Boolean cached = available;
        if (cached != null) return cached;
        synchronized (PodmanSandbox.class) {
            if (available != null) return available;
            if (!ProcessRunner.onPath("podman")) {
                available = false;
                return false;
            }
            ProcessRunner.Result r = ProcessRunner.run(
                    List.of("podman", "image", "exists", IMAGE), null, Map.of(), Duration.ofSeconds(6));
            available = r.ok();
            return available;
        }
    }

    @Override public String kind() { return "podman"; }
    @Override public Path workspace() { return workspace; }
    @Override public Path home() { return home; }
    @Override public boolean networkEnabled() { return network; }

    @Override
    public ExecResult exec(List<String> argv, Map<String, String> env, Duration timeout) throws SandboxException {
        try {
            Files.createDirectories(workspace);
            Files.createDirectories(home);
        } catch (Exception e) {
            throw new SandboxException("Cannot create sandbox folders", e);
        }
        List<String> command = new ArrayList<>(List.of(
                "podman", "run", "--rm",
                "--userns=keep-id",
                "--security-opt", "no-new-privileges",
                "--workdir", "/work",
                "--volume", workspace.toAbsolutePath() + ":/work:Z",
                "--volume", home.toAbsolutePath() + ":/home/bot:Z",
                "--env", "HOME=/home/bot",
                "--env", "TERM=dumb",
                "--env", "PATH=/home/bot/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/bin:/bin",
                "--network", network ? "host" : "none",
                "--cpus", String.format(java.util.Locale.ROOT, "%.2f", Math.max(0.1, limits.cpuPercent() / 100.0)),
                "--memory", Math.max(128, limits.ramMb()) + "m",
                "--pids-limit", "256"));
        env.forEach((k, v) -> { if (k != null && v != null) command.addAll(List.of("--env", k + "=" + v)); });
        command.add(IMAGE);
        if (argv == null || argv.isEmpty()) command.add("bash");
        else command.addAll(argv);

        long start = System.currentTimeMillis();
        ProcessRunner.Result result = ProcessRunner.run(command, null, Map.of(), timeout);
        return new ExecResult(String.join(" ", argv), result.exitCode(), result.stdout(), result.stderr(),
                result.timedOut(), System.currentTimeMillis() - start);
    }

    @Override
    public String describe() {
        return "podman (" + IMAGE + ") · " + (network ? "network on" : "network off")
                + " · CPU " + limits.cpuPercent() + "% · RAM " + limits.ramMb() + " MB";
    }
}
