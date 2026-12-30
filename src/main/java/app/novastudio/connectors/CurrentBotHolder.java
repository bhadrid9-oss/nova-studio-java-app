package app.novastudio.connectors;

import app.novastudio.bots.Bot;

/**
 * Small bridge used by connectors that need the current bot context while the
 * registry executes a call. Set and cleared by ConnectorRegistry around calls.
 */
public final class CurrentBotHolder {
    private static final ThreadLocal<Bot> CURRENT = new ThreadLocal<>();

    private CurrentBotHolder() {}

    public static void set(Bot bot) { CURRENT.set(bot); }
    public static Bot get() { return CURRENT.get(); }
    public static void clear() { CURRENT.remove(); }
}
