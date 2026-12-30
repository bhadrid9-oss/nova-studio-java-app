package app.novastudio.util;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public final class Strings {
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter FILE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    private Strings() {}

    public static String slugify(String input) {
        if (input == null) return "bot";
        String normalized = Normalizer.normalize(input, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+|-+$)", "");
        if (normalized.length() > 48) normalized = normalized.substring(0, 48).replaceAll("-+$", "");
        return normalized.isBlank() ? "bot" : normalized;
    }

    public static String stamp(Instant instant) {
        return STAMP.format(instant);
    }

    public static String fileStamp(Instant instant) {
        return FILE_STAMP.format(instant);
    }

    public static String truncate(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, Math.max(0, max - 1)) + "…";
    }

    public static String humanMb(long mb) {
        if (mb < 1024) return mb + " MB";
        return String.format(Locale.ROOT, "%.1f GB", mb / 1024.0);
    }

    public static String humanDuration(Duration d) {
        long s = Math.max(0, d.toSeconds());
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "m " + (s % 60) + "s";
        return (s / 3600) + "h " + ((s % 3600) / 60) + "m";
    }

    public static String lastLines(String text, int lines) {
        if (text == null || text.isBlank()) return "";
        String[] parts = text.split("\\R", -1);
        int start = Math.max(0, parts.length - lines);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < parts.length; i++) sb.append(parts[i]).append('\n');
        return sb.toString();
    }

    public static String initials(String name) {
        if (name == null || name.isBlank()) return "?";
        String[] words = name.trim().split("\\s+");
        if (words.length == 1) return words[0].substring(0, 1).toUpperCase(Locale.ROOT);
        return (words[0].substring(0, 1) + words[words.length - 1].substring(0, 1)).toUpperCase(Locale.ROOT);
    }

    public static String nullToEmpty(String s) { return s == null ? "" : s; }
}
