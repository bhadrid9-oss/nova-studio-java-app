package app.novastudio.connectors;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/** Opt-in bridge to an external tool. Implementations must use official APIs/CLIs only. */
public interface Connector extends AutoCloseable {
    String id();

    String displayName();

    String description();

    boolean isAvailable();

    boolean isAuthenticated();

    void authenticate() throws ConnectorException;

    List<ConnectorTool> listTools();

    /** Extra, argument-dependent approval check (e.g. opening a file outside the workspace). */
    default boolean requiresApproval(String tool, JsonNode args) { return false; }

    JsonNode call(String tool, JsonNode args) throws ConnectorException;

    default void close() {}
}
