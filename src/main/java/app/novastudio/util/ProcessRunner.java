package app.novastudio.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Small, dependency-free process runner. Every call uses an argv list (never a
 * concatenated host shell string), which keeps untrusted arguments from being
 * reinterpreted by a shell.
 */
public final class ProcessRunner {
    private static final int MAX_CAPTURE = 2 * 1024 * 1024;

    public record Result(int exitCode, String stdout, String stderr, boolean timedOut) {
        public boolean ok() { return !timedOut && exitCode == 0; }

        public String combined() {
            if (stderr == null || stderr.isBlank()) return stdout == null ? "" : stdout;
            if (stdout == null || stdout.isBlank()) return stderr;
            return stdout + "\n" + stderr;
        }
    }

    private ProcessRunner() {}

    public static Result run(List<String> argv, Path cwd, Map<String, String> env, Duration timeout) {
        return run(argv, cwd, env, timeout, null);
    }

    public static Result run(List<String> argv, Path cwd, Map<String, String> env, Duration timeout, String stdin) {
        List<String> command = new ArrayList<>(argv);
        ProcessBuilder pb = new ProcessBuilder(command);
        if (cwd != null && java.nio.file.Files.isDirectory(cwd)) {
            pb.directory(cwd.toFile());
        }
        if (env != null) {
            pb.environment().putAll(env);
        }
        Process process;
        try {
            process = pb.start();
        } catch (IOException e) {
            return new Result(-1, "", "Cannot start " + command.getFirst() + ": " + e.getMessage(), false);
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread outPump = pump(process.getInputStream(), out);
        Thread errPump = pump(process.getErrorStream(), err);

        if (stdin != null) {
            try (OutputStream os = process.getOutputStream()) {
                os.write(stdin.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // process may exit early; exit code still tells the story
            }
        } else {
            try { process.getOutputStream().close(); } catch (IOException ignored) {}
        }

        boolean finished;
        try {
            long millis = Math.max(250, timeout == null ? 30_000 : timeout.toMillis());
            finished = process.waitFor(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            finished = false;
        }
        if (!finished) {
            process.destroy();
            try {
                if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) process.destroyForcibly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        join(outPump);
        join(errPump);
        return new Result(finished ? process.exitValue() : -1,
                out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8), !finished);
    }

    private static Thread pump(InputStream in, ByteArrayOutputStream sink) {
        Thread t = Thread.ofVirtual().name("process-pump").start(() -> {
            byte[] buf = new byte[8192];
            int n;
            try (in) {
                while ((n = in.read(buf)) != -1) {
                    synchronized (sink) {
                        if (sink.size() < MAX_CAPTURE) {
                            sink.write(buf, 0, Math.min(n, MAX_CAPTURE - sink.size()));
                        }
                    }
                }
            } catch (IOException ignored) {}
        });
        return t;
    }

    private static void join(Thread t) {
        try { t.join(2000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    public static boolean onPath(String executable) {
        String path = System.getenv("PATH");
        if (path == null) return false;
        for (String dir : path.split(java.io.File.pathSeparator)) {
            if (dir.isBlank()) continue;
            java.nio.file.Path candidate = Path.of(dir, executable);
            if (java.nio.file.Files.isExecutable(candidate)) return true;
        }
        return false;
    }
}
