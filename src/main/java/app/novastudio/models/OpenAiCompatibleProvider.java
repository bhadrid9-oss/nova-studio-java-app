package app.novastudio.models;

import app.novastudio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Any OpenAI-compatible chat-completions endpoint (OpenAI, OpenRouter,
 * Together, LM Studio, vLLM, Ollama's OpenAI shim). Used only as an optional
 * fallback; the app never requires a cloud account.
 */
public final class OpenAiCompatibleProvider implements ModelProvider {
    private final String baseUrl;
    private final String model;
    private final Supplier<String> apiKeySupplier;
    private final String idPrefix;
    private final String remoteLabel;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public OpenAiCompatibleProvider(String baseUrl, String model, Supplier<String> apiKeySupplier) {
        this(baseUrl, model, apiKeySupplier, "openai", "remote");
    }

    public OpenAiCompatibleProvider(String baseUrl, String model, Supplier<String> apiKeySupplier,
                                    String idPrefix, String remoteLabel) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        this.baseUrl = url;
        this.model = model;
        this.apiKeySupplier = apiKeySupplier;
        this.idPrefix = idPrefix == null || idPrefix.isBlank() ? "openai" : idPrefix.trim();
        this.remoteLabel = remoteLabel == null || remoteLabel.isBlank() ? "remote" : remoteLabel.trim();
    }

    @Override public String id() { return idPrefix + ":" + model; }
    @Override public String displayName() { return model + " (" + remoteLabel + ")"; }
    @Override public boolean isLocal() { return false; }

    /** GET {baseUrl}/models with the API key; returns the catalog model ids. Used to test a key. */
    public java.util.List<String> listModels() throws ProviderException {
        String key = apiKeySupplier == null ? null : apiKeySupplier.get();
        if (key == null || key.isBlank()) {
            throw new ProviderException(ProviderException.FailureKind.AUTH,
                    "No API key configured for the remote provider", 401, null);
        }
        if (baseUrl.isBlank()) {
            throw new ProviderException(ProviderException.FailureKind.AUTH,
                    "No remote base URL configured", -1, null);
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/models"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + key)
                .header("Accept", "application/json")
                .GET()
                .build();
        try {
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() < 200 || res.statusCode() >= 300) {
                throw ProviderException.classify(res.statusCode(), res.body());
            }
            JsonNode root = Json.MAPPER.readTree(res.body());
            java.util.List<String> out = new java.util.ArrayList<>();
            JsonNode data = root.path("data");
            if (data.isArray()) {
                for (JsonNode m : data) {
                    String id = m.path("id").asText("");
                    if (!id.isBlank()) out.add(id);
                }
            }
            return out;
        } catch (ProviderException e) {
            throw e;
        } catch (IOException e) {
            throw ProviderException.network(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ProviderException.cancelled();
        }
    }

    @Override
    public void chat(ChatRequest request, Consumer<ChatChunk> onChunk) throws ProviderException {
        String key = apiKeySupplier == null ? null : apiKeySupplier.get();
        if (key == null || key.isBlank()) {
            throw new ProviderException(ProviderException.FailureKind.AUTH,
                    "No API key configured for the remote provider", 401, null);
        }
        if (baseUrl.isBlank()) {
            throw new ProviderException(ProviderException.FailureKind.AUTH,
                    "No remote base URL configured", -1, null);
        }
        try {
            doChat(request, key, request.format() != null, onChunk);
        } catch (ProviderException e) {
            // Some compatible endpoints reject response_format; retry once as plain chat.
            if (request.format() != null && e.statusCode() == 400) {
                doChat(request, key, false, onChunk);
            } else {
                throw e;
            }
        }
    }

    private void doChat(ChatRequest request, String key, boolean structured, Consumer<ChatChunk> onChunk)
            throws ProviderException {
        ObjectNode body = Json.object();
        body.put("model", model);
        body.put("stream", true);
        if (!request.options().isEmpty() && request.options().get("temperature") instanceof Number n) {
            body.put("temperature", n.doubleValue());
        }
        ArrayNode messages = body.putArray("messages");
        for (ChatMessage m : request.messages()) {
            ObjectNode node = messages.addObject();
            node.put("role", m.role());
            node.put("content", m.content());
            if (!m.toolCalls().isEmpty()) {
                ArrayNode calls = node.putArray("tool_calls");
                for (JsonNode call : m.toolCalls()) {
                    ObjectNode copy = calls.addObject();
                    copy.put("type", "function");
                    copy.set("function", call.path("function"));
                }
            }
        }
        if (!request.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            request.tools().forEach(tools::add);
        }
        if (request.toolChoice() != null) body.set("tool_choice", request.toolChoice());
        if (structured && request.format() != null) {
            ObjectNode rf = body.putObject("response_format");
            rf.put("type", "json_schema");
            ObjectNode schema = rf.putObject("json_schema");
            schema.put("name", "nova_step");
            schema.put("strict", false);
            schema.set("schema", request.format());
        }

        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<InputStream> response = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    String error = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    throw ProviderException.classify(response.statusCode(), error);
                }
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                String line;
                boolean done = false;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank()) continue;
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).trim();
                    if (data.equals("[DONE]")) {
                        onChunk.accept(ChatChunk.done("stop"));
                        done = true;
                        break;
                    }
                    JsonNode node = Json.treeOrNull(data);
                    if (node == null) continue;
                    if (node.has("error")) {
                        throw ProviderException.classify(400, node.path("error").toString());
                    }
                    JsonNode choices = node.path("choices");
                    if (!choices.isArray() || choices.isEmpty()) continue;
                    JsonNode choice = choices.get(0);
                    JsonNode delta = choice.path("delta");
                    String content = delta.path("content").asText("");
                    if (!content.isEmpty()) onChunk.accept(ChatChunk.token(content));
                    JsonNode toolCalls = delta.path("tool_calls");
                    if (toolCalls.isArray() && !toolCalls.isEmpty()) {
                        java.util.List<JsonNode> calls = new java.util.ArrayList<>();
                        toolCalls.forEach(calls::add);
                        onChunk.accept(ChatChunk.toolCalls(calls));
                    }
                    String reason = choice.path("finish_reason").asText("");
                    if (!reason.isEmpty() && !reason.equals("null")) {
                        onChunk.accept(ChatChunk.done(reason));
                        done = true;
                    }
                }
                if (!done) onChunk.accept(ChatChunk.done("stop"));
            }
        } catch (ProviderException e) {
            throw e;
        } catch (ChatCancelled e) {
            throw ProviderException.cancelled();
        } catch (IOException e) {
            throw ProviderException.network(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ProviderException.cancelled();
        }
    }
}
