package app.novastudio.sandbox;

import app.novastudio.util.ProcessRunner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bubblewrap sandbox: a new user/pid/net/uts/ipc namespace, a private HOME,
 * only the workspace writable, and nothing else of the laptop visible.
 */
public final class BwrapSandbox implements Sandbox {
    private static volatile Boolean available;

    private final String id;
    private final Path workspace;
    private final Path home;
    private final boolean network;
    private final ResourceLimiter limits;
    private final List<Path> grants;

    public BwrapSandbox(String id, Path workspace, Path home, boolean network,
                        ResourceLimiter limits, List<Path> grants) {
        this.id = id;
        this.workspace = workspace;
        this.home = home;
        this.network = network;
        this.limits = limits;
        this.grants = grants == null ? List.of() : List.copyOf(grants);
    }

    public static boolean available() {
        Boolean cached = available;
        if (cached != null) return cached;
        synchronized (BwrapSandbox.class) {
            if (available != null) return available;
            if (!ProcessRunner.onPath("bwrap")) {
                available = false;
                return false;
            }
            ProcessRunner.Result r = ProcessRunner.run(
                    List.of("bwrap", "--die-with-parent", "--unshare-all", "--ro-bind", "/", "/",
                            "--dev", "/dev", "--proc", "/proc", "/usr/bin/true"),
                    null, Map.of(), Duration.ofSeconds(8));
            available = r.ok();
            return available;
        }
    }

    @Override public String kind() { return "bubblewrap"; }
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
        List<String> command = new ArrayList<>();
        command.addAll(limits.prefix());
        command.addAll(List.of(
                "bwrap",
                "--die-with-parent",
                "--new-session",
                "--unshare-all",
                "--hostname", "nova-" + safe(id),
                "--clearenv",
                "--ro-bind", "/usr", "/usr",
                "--ro-bind", "/etc", "/etc",
                "--symlink", "usr/bin", "/bin",
                "--symlink", "usr/sbin", "/sbin",
                "--symlink", "usr/lib", "/lib"));
        Path lib64 = Path.of("/lib64");
        if (Files.isSymbolicLink(lib64) || Files.isDirectory(lib64)) {
            command.addAll(List.of("--symlink", "usr/lib", "/lib64"));
        }
        command.addAll(List.of(
                "--proc", "/proc",
                "--dev", "/dev",
                "--tmpfs", "/tmp",
                "--dir", "/run",
                "--dir", "/grants",
                "--bind", workspace.toAbsolutePath().toString(), "/work",
                "--bind", home.toAbsolutePath().toString(), "/home/bot",
                "--chdir", "/work"));
        if (network) {
            command.add("--share-net");
            // Keep DNS working when systemd-resolved manages /etc/resolv.conf.
            if (Files.exists(Path.of("/run/systemd/resolve"))) {
                command.addAll(List.of("--ro-bind", "/run/systemd/resolve", "/run/systemd/resolve"));
            }
        }
        int index = 0;
        for (Path grant : grants) {
            if (grant == null || !Files.isDirectory(grant)) continue;
            String target = "/grants/" + safe(grant.getFileName() == null ? "folder" + index : grant.getFileName().toString());
            command.addAll(List.of("--bind", grant.toAbsolutePath().toString(), target));
            index++;
        }
        command.addAll(List.of(
                "--setenv", "HOME", "/home/bot",
                "--setenv", "USER", "nova",
                "--setenv", "LOGNAME", "nova",
                "--setenv", "SHELL", "/bin/bash",
                "--setenv", "TERM", "dumb",
                "--setenv", "LANG", "C.UTF-8",
                "--setenv", "TMPDIR", "/tmp",
                "--setenv", "PATH", "/home/bot/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/bin:/bin",
                "--setenv", "NOVA_BOT", safe(id)));
        for (var e : env.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) continue;
            command.addAll(List.of("--setenv", e.getKey(), e.getValue()));
        }
        command.add("--");
        if (argv == null || argv.isEmpty()) command.add("bash");
        else command.addAll(argv);

        long start = System.currentTimeMillis();
        ProcessRunner.Result result = ProcessRunner.run(command, null, Map.of(), timeout);
        return new ExecResult(String.join(" ", argv), result.exitCode(), result.stdout(), result.stderr(),
                result.timedOut(), System.currentTimeMillis() - start);
    }

    @Override
    public String describe() {
        return "bubblewrap · " + (network ? "network on" : "network off") + " · " + limits.describe();
    }

    private static String safe(String value) {
        String s = value == null ? "bot" : value.replaceAll("[^a-zA-Z0-9_.-]", "-");
        return s.length() > 40 ? s.substring(0, 40) : s;
    }
}
