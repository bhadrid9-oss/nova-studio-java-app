package app.novastudio.models;

import java.util.function.Consumer;

public final class OllamaProvider implements ModelProvider {
    private final OllamaApi api;
    private final String model;

    public OllamaProvider(OllamaApi api, String model) {
        this.api = api;
        this.model = model;
    }

    @Override public String id() { return "ollama:" + model; }
    @Override public String displayName() { return model; }
    @Override public boolean isLocal() { return true; }

    @Override
    public void chat(ChatRequest request, Consumer<ChatChunk> onChunk) throws ProviderException {
        api.chat(request.withModel(model), onChunk);
    }
}
