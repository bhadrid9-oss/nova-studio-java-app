package app.novastudio.sandbox;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Resolves agent-supplied paths under the bot workspace, rejecting absolute
 * paths, ".." traversal and symlink escapes (including symlinked parents).
 */
public final class SandboxPaths {
    public static final class Violation extends Exception {
        public Violation(String message) { super(message); }
    }

    private SandboxPaths() {}

    public static Path resolve(Path workspace, String untrusted) throws Violation {
        String raw = untrusted == null ? "" : untrusted.trim();
        if (raw.indexOf('\0') >= 0) throw new Violation("Path contains a NUL byte");
        if (raw.isEmpty() || raw.equals(".") || raw.equals("./")) return workspace;
        Path relative;
        try {
            relative = Path.of(raw);
        } catch (Exception e) {
            throw new Violation("Invalid path: " + raw);
        }
        if (relative.isAbsolute()) throw new Violation("Absolute paths are not allowed: " + raw);
        for (Path part : relative) {
            if (part.toString().equals("..")) throw new Violation("Path traversal is not allowed: " + raw);
        }
        Path base = workspace.toAbsolutePath().normalize();
        Path resolved = base.resolve(relative).normalize();
        if (!resolved.startsWith(base)) throw new Violation("Path escapes the workspace: " + raw);

        Path realBase = real(base);
        Path probe = resolved;
        while (probe != null && !Files.exists(probe, LinkOption.NOFOLLOW_LINKS)) {
            probe = probe.getParent();
        }
        if (probe == null) throw new Violation("No usable parent for " + raw);
        Path realProbe = real(probe);
        if (!realProbe.startsWith(realBase)) {
            throw new Violation("Symlink escapes the workspace: " + raw);
        }
        return resolved;
    }

    public static boolean isInside(Path workspace, Path candidate) {
        try {
            return real(candidate).startsWith(real(workspace));
        } catch (Exception e) {
            return false;
        }
    }

    private static Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }
}
