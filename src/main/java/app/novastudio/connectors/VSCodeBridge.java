package app.novastudio.connectors;

import app.novastudio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

/**
 * Loopback HTTP client for the Nova Studio VS Code companion extension.
 * Only talks to 127.0.0.1 using the port/token file written by the extension
 * in the user's config dir (~/.config/nova-studio/vscode-bridge.json).
 */
public final class VSCodeBridge {
    private static final Logger log = LoggerFactory.getLogger(VSCodeBridge.class);
    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private record Endpoint(int port, String token) {}

    private final Path infoFile;
    private final HttpClient http;

    public VSCodeBridge() {
        this(defaultInfoFile());
    }

    public VSCodeBridge(Path infoFile) {
        this.infoFile = infoFile;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(500))
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    static Path defaultInfoFile() {
        String override = System.getenv("NOVA_VSCODE_BRIDGE_FILE");
        if (override != null && !override.isBlank()) return Path.of(override.trim());
        return Path.of(System.getProperty("user.home"), ".config", "nova-studio", "vscode-bridge.json");
    }

    /** True only when the extension's loopback server authenticates our health probe. */
    public boolean health() {
        Optional<Endpoint> endpoint = readEndpoint();
        if (endpoint.isEmpty()) return false;
        try {
            HttpRequest request = request(endpoint.get(), "/health")
                    .timeout(HEALTH_TIMEOUT)
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) return false;
            JsonNode body = Json.treeOrNull(response.body());
            return body != null && body.path("ok").asBoolean(false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            log.debug("VS Code bridge health probe failed: {}", e.getMessage());
            return false;
        }
    }

    public JsonNode openFile(String absolutePath, Integer line) throws ConnectorException {
        ObjectNode body = Json.object();
        body.put("path", absolutePath);
        if (line != null && line >= 1) body.put("line", line);
        return post("/openFile", body);
    }

    public JsonNode listEditors() throws ConnectorException {
        return execute("/editors", "GET", null, REQUEST_TIMEOUT);
    }

    public JsonNode runTask(String taskName) throws ConnectorException {
        ObjectNode body = Json.object();
        body.put("task", taskName);
        return post("/runTask", body);
    }

    public JsonNode diagnostics(String absolutePath) throws ConnectorException {
        ObjectNode body = Json.object();
        if (absolutePath != null && !absolutePath.isBlank()) body.put("path", absolutePath);
        return post("/diagnostics", body);
    }

    private JsonNode post(String path, JsonNode body) throws ConnectorException {
        return execute(path, "POST", body, REQUEST_TIMEOUT);
    }

    private JsonNode execute(String path, String method, JsonNode body, Duration timeout) throws ConnectorException {
        Optional<Endpoint> endpoint = readEndpoint();
        if (endpoint.isEmpty()) throw notRunning(null);
        HttpRequest.Builder builder = request(endpoint.get(), path).timeout(timeout);
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(method, HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8));
        }
        try {
            HttpResponse<String> response = http.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode parsed = Json.treeOrNull(response.body());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                if (parsed == null) throw new ConnectorException("VS Code bridge returned an invalid JSON response");
                return parsed;
            }
            String message = parsed != null ? parsed.path("error").asText("") : "";
            if (message.isBlank()) message = response.body() == null ? "" : response.body().trim();
            if (message.length() > 500) message = message.substring(0, 500) + "…";
            throw new ConnectorException("VS Code bridge error (" + response.statusCode() + ")"
                    + (message.isBlank() ? "" : ": " + message));
        } catch (ConnectorException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConnectorException("VS Code bridge request interrupted", e);
        } catch (IOException e) {
            throw notRunning(e);
        }
    }

    private HttpRequest.Builder request(Endpoint endpoint, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + endpoint.port() + path))
                .header("Authorization", "Bearer " + endpoint.token())
                .header("Accept", "application/json");
    }

    private Optional<Endpoint> readEndpoint() {
        try {
            if (!Files.isRegularFile(infoFile)) return Optional.empty();
            JsonNode node = Json.MAPPER.readTree(Files.readString(infoFile));
            if (node == null || !node.isObject()) return Optional.empty();
            int port = node.path("port").asInt(-1);
            String token = node.path("token").asText("");
            if (port <= 0 || port > 65535 || token.isBlank()) return Optional.empty();
            return Optional.of(new Endpoint(port, token));
        } catch (Exception e) {
            log.debug("Cannot read VS Code bridge info {}: {}", infoFile, e.getMessage());
            return Optional.empty();
        }
    }

    private static ConnectorException notRunning(Throwable cause) {
        return new ConnectorException("VS Code bridge is not running. Install the companion extension "
                + "with scripts/install-vscode-bridge.sh, reload VS Code, then click Reload MCP.", cause);
    }
}
