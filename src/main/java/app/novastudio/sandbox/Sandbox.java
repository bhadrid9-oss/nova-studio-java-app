package app.novastudio.sandbox;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public interface Sandbox extends AutoCloseable {
    String kind();

    Path workspace();

    Path home();

    boolean networkEnabled();

    ExecResult exec(List<String> argv, Map<String, String> env, Duration timeout) throws SandboxException;

    default ExecResult shell(String script, Duration timeout) throws SandboxException {
        return exec(List.of("bash", "--noprofile", "--norc", "-c", script), Map.of(), timeout);
    }

    String describe();

    default void close() {}
}
