package app.novastudio.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * All mutable Nova Studio state lives under one root (default {@code ~/NovaStudio}),
 * so a user can back up, inspect or delete the whole studio in one place.
 * Override with the {@code NOVA_HOME} environment variable (used by tests too).
 */
public final class AppPaths {
    private final Path root;

    public AppPaths(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public static AppPaths createDefault() {
        String env = System.getenv("NOVA_HOME");
        Path root = (env != null && !env.isBlank())
                ? Path.of(env)
                : Path.of(System.getProperty("user.home"), "NovaStudio");
        return new AppPaths(root);
    }

    public Path root() { return root; }
    public Path bots() { return root.resolve("bots"); }
    public Path bot(String slug) { return bots().resolve(slug); }
    public Path db() { return root.resolve("studio.db"); }
    public Path logs() { return root.resolve("logs"); }
    public Path catalog() { return root.resolve("models.json"); }
    public Path cache() { return root.resolve("cache"); }
    public Path connectors() { return root.resolve("connectors"); }
    public Path secrets() { return root.resolve("secrets.enc"); }
    public Path extensions() { return root.resolve("extensions"); }

    public AppPaths ensure() {
        try {
            Files.createDirectories(root);
            Files.createDirectories(bots());
            Files.createDirectories(logs());
            Files.createDirectories(cache());
            Files.createDirectories(connectors());
            Files.createDirectories(extensions());
        } catch (IOException e) {
            throw new UncheckedIoException("Cannot create Nova Studio directories under " + root, e);
        }
        return this;
    }

    public static final class UncheckedIoException extends RuntimeException {
        public UncheckedIoException(String message, Throwable cause) { super(message, cause); }
    }
}
