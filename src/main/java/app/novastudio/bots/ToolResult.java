package app.novastudio.bots;

public record ToolResult(boolean ok, String output, boolean stop, String summary) {
    public static ToolResult ok(String output) { return new ToolResult(true, output, false, firstLine(output)); }
    public static ToolResult fail(String message) { return new ToolResult(false, message, false, firstLine(message)); }
    public static ToolResult finish(String summary) { return new ToolResult(true, summary, true, "finished"); }

    private static String firstLine(String s) {
        if (s == null) return "";
        String t = s.strip();
        int nl = t.indexOf('\n');
        String line = nl >= 0 ? t.substring(0, nl) : t;
        return line.length() > 180 ? line.substring(0, 177) + "…" : line;
    }
}
