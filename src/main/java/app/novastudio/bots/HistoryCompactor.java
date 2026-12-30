package app.novastudio.bots;

import app.novastudio.models.ChatMessage;
import app.novastudio.util.Strings;

import java.util.ArrayList;
import java.util.List;

/**
 * Small-model friendly history compaction: keep the recent turns verbatim and
 * replace older turns with a bounded, deterministic summary. No extra model call
 * is needed, which keeps latency predictable on an 8 GB laptop.
 */
public final class HistoryCompactor {
    private HistoryCompactor() {}

    public static List<ChatMessage> compact(List<ChatMessage> history, int maxChars, int keepLast) {
        if (history == null) return List.of();
        List<ChatMessage> relevant = history.stream()
                .filter(m -> "user".equals(m.role()) || "assistant".equals(m.role()))
                .toList();
        int chars = relevant.stream().mapToInt(m -> m.content().length()).sum();
        if (chars <= maxChars && relevant.size() <= 16) return List.copyOf(relevant);

        int keep = Math.max(2, keepLast);
        int split = Math.max(0, relevant.size() - keep);
        List<ChatMessage> older = relevant.subList(0, split);
        List<ChatMessage> recent = relevant.subList(split, relevant.size());
        StringBuilder summary = new StringBuilder();
        for (ChatMessage m : older) {
            summary.append(m.role()).append(": ").append(m.content().replaceAll("\\s+", " ")).append('\n');
        }
        String compacted = Strings.truncate(summary.toString(), Math.min(2500, Math.max(800, maxChars / 3)));
        List<ChatMessage> out = new ArrayList<>();
        out.add(ChatMessage.system("Earlier conversation summary (older turns compacted):\n" + compacted));
        out.addAll(recent);
        return out;
    }

    public static List<ChatMessage> last(List<ChatMessage> history, int count) {
        if (history == null || history.isEmpty()) return List.of();
        int from = Math.max(0, history.size() - count);
        return List.copyOf(history.subList(from, history.size()));
    }
}
