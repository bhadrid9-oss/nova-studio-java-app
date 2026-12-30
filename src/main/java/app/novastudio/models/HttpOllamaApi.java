package app.novastudio.models;

import app.novastudio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * NDJSON-over-HTTP client for Ollama. All methods block; call them from a
 * virtual thread, never from the JavaFX application thread.
 */
public final class HttpOllamaApi implements OllamaApi {
    private static final Logger log = LoggerFactory.getLogger(HttpOllamaApi.class);

    private final String baseUrl;
    private final HttpClient http;
    private final Duration connectTimeout;

    public HttpOllamaApi(String baseUrl) {
        String url = baseUrl == null ? "http://localhost:11434" : baseUrl.trim();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "http://" + url;
        this.baseUrl = url;
        this.connectTimeout = Duration.ofSeconds(4);
        this.http = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    @Override public String baseUrl() { return baseUrl; }

    @Override
    public boolean reachable() {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/api/version"))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            return res.statusCode() >= 200 && res.statusCode() < 300;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public List<ModelInfo> tags() throws ProviderException {
        JsonNode root = requestJson("GET", "/api/tags", null, Duration.ofSeconds(8));
        List<ModelInfo> out = new ArrayList<>();
        JsonNode models = root.path("models");
        if (models.isArray()) {
            for (JsonNode m : models) {
                ModelInfo base = parseTag(m);
                ModelInfo enriched = base;
                try {
                    ModelInfo shown = show(base.name());
                    enriched = merge(base, shown);
                } catch (ProviderException e) {
                    log.debug("Could not read license for {}: {}", base.name(), e.getMessage());
                }
                out.add(enriched);
            }
        }
        return out;
    }

    @Override
    public ModelInfo show(String model) throws ProviderException {
        ObjectNode body = Json.object();
        body.put("model", model);
        JsonNode root = requestJson("POST", "/api/show", body, Duration.ofSeconds(15));
        JsonNode details = root.path("details");
        String licenseText = textOf(root.path("license"));
        if (licenseText.isBlank()) licenseText = textOf(root.path("licenses"));
        String family = details.path("family").asText("");
        double params = parseParams(details.path("parameter_size").asText(""));
        JsonNode info = root.path("model_info");
        if (info.isObject()) {
            var fields = info.fields();
            while (fields.hasNext()) {
                var entry = fields.next();
                if (entry.getKey().endsWith("parameter_count") && entry.getValue().isNumber()) {
                    double candidate = entry.getValue().asDouble() / 1_000_000_000.0;
                    if (candidate > 0.05) params = candidate;
                }
            }
        }
        String licenseName = ModelInfo.detectLicenseName(licenseText, family);
        return new ModelInfo(model, 0, params,
                details.path("parameter_size").asText(""), details.path("quantization_level").asText(""),
                family, licenseName, licenseText, "", "");
    }

    @Override
    public void pull(String model, Consumer<PullProgress> progress, BooleanSupplier cancelled) throws ProviderException {
        ObjectNode body = Json.object();
        body.put("model", model);
        body.put("stream", true);
        progress.accept(PullProgress.starting(model));
        stream("POST", "/api/pull", body, null, cancelled, line -> {
            JsonNode node = Json.treeOrNull(line);
            if (node == null) return;
            if (node.hasNonNull("error")) {
                throw new RuntimeException(node.path("error").asText());
            }
            String status = node.path("status").asText("working");
            long total = node.path("total").asLong(0);
            long completed = node.path("completed").asLong(0);
            boolean done = status.toLowerCase(Locale.ROOT).contains("success");
            progress.accept(new PullProgress(status, completed, total, done, null));
        });
    }

    @Override
    public void delete(String model) throws ProviderException {
        ObjectNode body = Json.object();
        body.put("model", model);
        try {
            requestJson("DELETE", "/api/delete", body, Duration.ofSeconds(15));
        } catch (ProviderException e) {
            if (e.statusCode() == 405) {
                requestJson("POST", "/api/delete", body, Duration.ofSeconds(15));
            } else {
                throw e;
            }
        }
    }

    @Override
    public void chat(ChatRequest request, Consumer<ChatChunk> onChunk) throws ProviderException {
        ObjectNode body = Json.object();
        body.put("model", request.model());
        body.put("stream", true);
        body.put("keep_alive", request.keepAlive());
        ArrayNode messages = body.putArray("messages");
        for (ChatMessage message : request.messages()) {
            ObjectNode m = messages.addObject();
            m.put("role", message.role());
            m.put("content", message.content());
            if (message.name() != null && !message.name().isBlank()) m.put("name", message.name());
            if (!message.toolCalls().isEmpty()) {
                ArrayNode calls = m.putArray("tool_calls");
                for (JsonNode call : message.toolCalls()) {
                    ObjectNode copy = calls.addObject();
                    copy.put("type", "function");
                    copy.set("function", call.path("function"));
                }
            }
        }
        if (request.format() != null) body.set("format", request.format());
        if (!request.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            request.tools().forEach(tools::add);
        }
        if (request.toolChoice() != null) body.set("tool_choice", request.toolChoice());
        if (!request.options().isEmpty()) {
            ObjectNode opts = body.putObject("options");
            request.options().forEach((k, v) -> opts.set(k, Json.MAPPER.valueToTree(v)));
        }
        stream("POST", "/api/chat", body, null, () -> false, line -> {
            JsonNode node = Json.treeOrNull(line);
            if (node == null) return;
            if (node.hasNonNull("error")) {
                throw new RuntimeException(node.path("error").asText());
            }
            JsonNode msg = node.path("message");
            String content = msg.path("content").asText("");
            String thinking = msg.path("thinking").asText("");
            boolean done = node.path("done").asBoolean(false);
            if (!content.isEmpty() || !thinking.isEmpty()) {
                onChunk.accept(new ChatChunk(content.isEmpty() ? null : content,
                        thinking.isEmpty() ? null : thinking, false, null));
            }
            JsonNode toolCalls = msg.path("tool_calls");
            if (toolCalls.isArray() && !toolCalls.isEmpty()) {
                java.util.List<JsonNode> calls = new ArrayList<>();
                toolCalls.forEach(calls::add);
                onChunk.accept(ChatChunk.toolCalls(calls));
            }
            if (done) {
                onChunk.accept(ChatChunk.done(node.path("done_reason").asText("stop")));
            }
        });
    }

    @Override
    public void load(String model, String keepAlive) throws ProviderException {
        ObjectNode body = Json.object();
        body.put("model", model);
        body.put("prompt", "");
        body.put("stream", false);
        body.put("keep_alive", keepAlive == null ? "20m" : keepAlive);
        requestJson("POST", "/api/generate", body, Duration.ofSeconds(120));
    }

    @Override
    public void unload(String model) throws ProviderException {
        ObjectNode body = Json.object();
        body.put("model", model);
        body.put("prompt", "");
        body.put("stream", false);
        body.put("keep_alive", 0);
        requestJson("POST", "/api/generate", body, Duration.ofSeconds(30));
    }

    // ------------------------------------------------------------------

    private JsonNode requestJson(String method, String path, ObjectNode body, Duration timeout) throws ProviderException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json");
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(method, HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8));
        }
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw ProviderException.classify(response.statusCode(), response.body());
            }
            return Json.MAPPER.readTree(response.body());
        } catch (ProviderException e) {
            throw e;
        } catch (IOException e) {
            throw ProviderException.network(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ProviderException.cancelled();
        }
    }

    private void stream(String method, String path, ObjectNode body, Duration timeout,
                        BooleanSupplier cancelled, Consumer<String> lineConsumer) throws ProviderException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .header("Accept", "application/x-ndjson")
                .method(method, HttpRequest.BodyPublishers.ofString(Json.write(body), StandardCharsets.UTF_8));
        if (timeout != null) builder.timeout(timeout);
        try {
            HttpResponse<InputStream> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    String errorBody = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    throw ProviderException.classify(response.statusCode(), errorBody);
                }
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                String line;
                while ((line = reader.readLine()) != null) {
                    if (cancelled.getAsBoolean()) throw ProviderException.cancelled();
                    if (line.isBlank()) continue;
                    try {
                        lineConsumer.accept(line);
                    } catch (RuntimeException e) {
                        if (e instanceof ChatCancelled) throw ProviderException.cancelled();
                        throw inlineError(e.getMessage());
                    }
                }
            }
        } catch (ProviderException e) {
            throw e;
        } catch (IOException e) {
            if (cancelled.getAsBoolean()) throw ProviderException.cancelled();
            throw ProviderException.network(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ProviderException.cancelled();
        }
    }

    private static ProviderException inlineError(String message) {
        String lower = message == null ? "" : message.toLowerCase(Locale.ROOT);
        if (lower.contains("quota") || lower.contains("credit")) {
            return ProviderException.classify(402, message);
        }
        if (lower.contains("rate limit")) return ProviderException.classify(429, message);
        if (lower.contains("not found") || lower.contains("try pulling")) return ProviderException.classify(404, message);
        if (lower.contains("memory") || lower.contains("out of")) return ProviderException.classify(507, message);
        return new ProviderException(ProviderException.FailureKind.SERVER, message);
    }

    private static ModelInfo parseTag(JsonNode m) {
        String name = m.path("name").asText(m.path("model").asText(""));
        JsonNode details = m.path("details");
        String parameterSize = details.path("parameter_size").asText("");
        String family = details.path("family").asText("");
        return new ModelInfo(name,
                m.path("size").asLong(0) / (1024 * 1024),
                parseParams(parameterSize),
                parameterSize,
                details.path("quantization_level").asText(""),
                family,
                ModelInfo.detectLicenseName("", family),
                "",
                m.path("modified_at").asText(""),
                m.path("digest").asText(""));
    }

    private static ModelInfo merge(ModelInfo base, ModelInfo shown) {
        return new ModelInfo(
                base.name(),
                base.sizeMb(),
                shown.paramsB() > 0 ? shown.paramsB() : base.paramsB(),
                !shown.parameterSize().isBlank() ? shown.parameterSize() : base.parameterSize(),
                !shown.quantization().isBlank() ? shown.quantization() : base.quantization(),
                !shown.family().isBlank() ? shown.family() : base.family(),
                shown.licenseName(),
                shown.licenseText(),
                base.modifiedAt(),
                base.digest());
    }

    private static double parseParams(String text) {
        if (text == null || text.isBlank()) return 0;
        String s = text.trim().toUpperCase(Locale.ROOT);
        try {
            if (s.endsWith("B")) return Double.parseDouble(s.substring(0, s.length() - 1));
            if (s.endsWith("M")) return Double.parseDouble(s.substring(0, s.length() - 1)) / 1000.0;
            return Double.parseDouble(s) / 1_000_000_000.0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String textOf(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return "";
        if (node.isTextual()) return node.asText();
        if (node.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode n : node) {
                if (!sb.isEmpty()) sb.append("\n\n");
                sb.append(n.asText());
            }
            return sb.toString();
        }
        return node.toString();
    }
}
