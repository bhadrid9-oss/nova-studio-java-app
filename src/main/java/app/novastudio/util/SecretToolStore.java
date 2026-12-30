package app.novastudio.util;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** libsecret backend: the preferred store on KDE/GNOME desktops. */
public final class SecretToolStore implements SecretStore {
    private static final String SERVICE = "novastudio";

    @Override
    public Optional<String> get(String key) throws SecretException {
        ProcessRunner.Result r = ProcessRunner.run(
                List.of("secret-tool", "lookup", "service", SERVICE, "key", key),
                null, Map.of(), Duration.ofSeconds(10));
        if (r.exitCode() == 1) return Optional.empty();
        if (!r.ok()) throw new SecretException("secret-tool lookup failed: " + r.stderr());
        return Optional.of(r.stdout());
    }

    @Override
    public void put(String key, String value) throws SecretException {
        ProcessRunner.Result r = ProcessRunner.run(
                List.of("secret-tool", "store", "--label", "Nova Studio: " + key,
                        "service", SERVICE, "key", key),
                null, Map.of(), Duration.ofSeconds(10), value);
        if (!r.ok()) throw new SecretException("secret-tool store failed: " + r.stderr());
    }

    @Override
    public void remove(String key) throws SecretException {
        ProcessRunner.Result r = ProcessRunner.run(
                List.of("secret-tool", "clear", "service", SERVICE, "key", key),
                null, Map.of(), Duration.ofSeconds(10));
        if (!r.ok() && r.exitCode() != 1) throw new SecretException("secret-tool clear failed: " + r.stderr());
    }

    @Override public boolean available() { return ProcessRunner.onPath("secret-tool"); }
    @Override public String backend() { return "libsecret (secret-tool)"; }
}
