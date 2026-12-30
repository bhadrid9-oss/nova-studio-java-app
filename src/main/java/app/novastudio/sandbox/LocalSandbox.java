package app.novastudio.sandbox;

import app.novastudio.util.ProcessRunner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Last-resort fallback when neither bwrap nor Podman is installed. File tools
 * remain path-confined, but commands are NOT isolated. The UI clearly says so.
 */
public final class LocalSandbox implements Sandbox {
    private final Path workspace;
    private final Path home;
    private final boolean network;
    private final ResourceLimiter limits;

    public LocalSandbox(Path workspace, Path home, boolean network, ResourceLimiter limits) {
        this.workspace = workspace;
        this.home = home;
        this.network = network;
        this.limits = limits;
    }

    @Override public String kind() { return "local"; }
    @Override public Path workspace() { return workspace; }
    @Override public Path home() { return home; }
    @Override public boolean networkEnabled() { return network; }

    @Override
    public ExecResult exec(List<String> argv, Map<String, String> env, Duration timeout) throws SandboxException {
        try {
            Files.createDirectories(workspace);
            Files.createDirectories(home);
        } catch (Exception e) {
            throw new SandboxException("Cannot create workspace", e);
        }
        Map<String, String> environment = new LinkedHashMap<>();
        environment.put("HOME", home.toAbsolutePath().toString());
        environment.put("TMPDIR", workspace.toAbsolutePath().toString());
        environment.put("NOVA_SANDBOX", "local-unsafe");
        environment.putAll(env);
        long start = System.currentTimeMillis();
        ProcessRunner.Result result = ProcessRunner.run(argv == null ? List.of("bash") : argv,
                workspace, environment, timeout);
        return new ExecResult(String.join(" ", argv == null ? List.of() : argv),
                result.exitCode(), result.stdout(), result.stderr(), result.timedOut(),
                System.currentTimeMillis() - start);
    }

    @Override
    public String describe() {
        return "UNISOLATED local shell · " + (network ? "network on" : "network off");
    }
}
