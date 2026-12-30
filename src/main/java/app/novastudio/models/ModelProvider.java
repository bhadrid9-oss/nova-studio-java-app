package app.novastudio.models;

/** Where a chat completion can come from. Ollama is the default local provider. */
public interface ModelProvider {
    String id();

    String displayName();

    boolean isLocal();

    void chat(ChatRequest request, java.util.function.Consumer<ChatChunk> onChunk) throws ProviderException;
}
