package app.novastudio.builder;

import app.novastudio.bots.Bot;
import app.novastudio.sandbox.Sandbox;

/** Swappable "craft anything" backend (for example an external recreation agent). */
public interface Builder {
    String name();

    boolean available();

    Result build(Bot bot, Sandbox sandbox, String request) throws BuilderException;

    record Result(boolean ok, String output, String artifactPath) {}
}
