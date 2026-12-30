package app.novastudio.models;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Thin, testable surface over Ollama's documented REST API. */
public interface OllamaApi {
    String baseUrl();

    boolean reachable();

    List<ModelInfo> tags() throws ProviderException;

    ModelInfo show(String model) throws ProviderException;

    void pull(String model, Consumer<PullProgress> progress, BooleanSupplier cancelled) throws ProviderException;

    void delete(String model) throws ProviderException;

    void chat(ChatRequest request, Consumer<ChatChunk> onChunk) throws ProviderException;

    void load(String model, String keepAlive) throws ProviderException;

    void unload(String model) throws ProviderException;
}
