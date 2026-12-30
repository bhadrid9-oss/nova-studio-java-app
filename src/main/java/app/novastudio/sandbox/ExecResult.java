package app.novastudio.sandbox;

public record ExecResult(
        String command,
        int exitCode,
        String stdout,
        String stderr,
        boolean timedOut,
        long durationMs
) {
    public boolean ok() { return !timedOut && exitCode == 0; }

    public String output() {
        StringBuilder sb = new StringBuilder();
        if (stdout != null && !stdout.isBlank()) sb.append(stdout);
        if (stderr != null && !stderr.isBlank()) {
            if (!sb.isEmpty()) sb.append('\n');
            sb.append(stderr);
        }
        return sb.toString();
    }

    public String summary() {
        if (timedOut) return "timed out after " + durationMs + " ms";
        if (exitCode == 0) return "ok";
        return "exit " + exitCode + (stderr == null || stderr.isBlank() ? "" : ": " + firstLine(stderr));
    }

    private static String firstLine(String s) {
        String t = s.strip();
        int nl = t.indexOf('\n');
        String line = nl >= 0 ? t.substring(0, nl) : t;
        return line.length() > 240 ? line.substring(0, 237) + "…" : line;
    }
}
