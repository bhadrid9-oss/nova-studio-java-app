package app.novastudio.models;

/** Thrown from a token sink to abort a streamed chat immediately. */
public final class ChatCancelled extends RuntimeException {
    public ChatCancelled() { super("Chat cancelled"); }
}
