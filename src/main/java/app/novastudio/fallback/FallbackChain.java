package app.novastudio.fallback;

import app.novastudio.bots.Bot;
import app.novastudio.models.ProviderException;
import app.novastudio.models.ProviderFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Ordered fallback: primary → bigger local → tiny local, preserving the same
 * conversation. Switching happens only before any token is emitted, so a
 * partial answer is never duplicated.
 */
public final class FallbackChain {
    public record SwitchEvent(ModelTarget from, ModelTarget to, ProviderException reason) {
        public String message() {
            return "Switched to " + to.displayName() + " (" + reason.kind().name().toLowerCase() + ")";
        }
    }

    @FunctionalInterface
    public interface Attempt<T> {
        T run(ModelTarget target) throws ProviderException;
    }

    @FunctionalInterface
    public interface Resolver {
        app.novastudio.models.ModelProvider resolve(ModelTarget target) throws ProviderException;
    }

    private final List<ModelTarget> targets;

    public FallbackChain(List<ModelTarget> targets) {
        if (targets == null || targets.isEmpty()) throw new IllegalArgumentException("Fallback chain is empty");
        this.targets = List.copyOf(targets);
    }

    public static FallbackChain forBot(Bot bot, String defaultLocalModel) {
        Set<String> seen = new LinkedHashSet<>();
        List<ModelTarget> targets = new ArrayList<>();
        add(targets, seen, bot.model());
        for (String spec : bot.fallbackChain()) add(targets, seen, spec);
        boolean hasLocal = targets.stream().anyMatch(ModelTarget::isLocal);
        if (!hasLocal) {
            add(targets, seen, defaultLocalModel == null || defaultLocalModel.isBlank()
                    ? "ollama:qwen2.5:0.5b" : defaultLocalModel);
        }
        return new FallbackChain(targets);
    }

    private static void add(List<ModelTarget> targets, Set<String> seen, String spec) {
        ModelTarget target = ModelTarget.parse(spec, null);
        if (seen.add(target.spec().toLowerCase())) targets.add(target);
    }

    public List<ModelTarget> targets() { return targets; }

    public ModelTarget primary() { return targets.getFirst(); }

    public <T> T run(Attempt<T> attempt, Consumer<SwitchEvent> onSwitch) throws ProviderException {
        ProviderException last = null;
        for (int i = 0; i < targets.size(); i++) {
            ModelTarget target = targets.get(i);
            try {
                return attempt.run(target);
            } catch (ProviderException e) {
                last = e;
                boolean canSwitch = e.switchable() && i < targets.size() - 1;
                if (!canSwitch) throw e;
                if (onSwitch != null) onSwitch.accept(new SwitchEvent(target, targets.get(i + 1), e));
            }
        }
        throw last == null
                ? new ProviderException(ProviderException.FailureKind.UNKNOWN, "No model could answer")
                : last;
    }

    /** Streaming variant that guards against duplicated partial output. */
    public static Result stream(FallbackChain chain,
                                Resolver resolver,
                                app.novastudio.models.ChatRequest request,
                                Consumer<app.novastudio.models.ChatChunk> sink,
                                Consumer<SwitchEvent> onSwitch) throws ProviderException {
        return stream(chain, resolver, request, sink, onSwitch, () -> false);
    }

    /** Streaming variant that guards against duplicated partial output. */
    public static Result stream(FallbackChain chain,
                                Resolver resolver,
                                app.novastudio.models.ChatRequest request,
                                Consumer<app.novastudio.models.ChatChunk> sink,
                                Consumer<SwitchEvent> onSwitch,
                                java.util.function.BooleanSupplier cancelled) throws ProviderException {
        ProviderException last = null;
        List<SwitchEvent> events = new ArrayList<>();
        for (int i = 0; i < chain.targets.size(); i++) {
            ModelTarget target = chain.targets.get(i);
            boolean[] emitted = {false};
            try {
                var provider = resolver.resolve(target);
                provider.chat(request, chunk -> {
                    if (cancelled.getAsBoolean()) throw new app.novastudio.models.ChatCancelled();
                    if (chunk.hasContent() || chunk.hasThinking()) emitted[0] = true;
                    sink.accept(chunk);
                });
                return new Result(target, !events.isEmpty(), events);
            } catch (ProviderException e) {
                last = e;
                if (!e.switchable() || emitted[0] || i == chain.targets.size() - 1) throw e;
                SwitchEvent event = new SwitchEvent(target, chain.targets.get(i + 1), e);
                events.add(event);
                if (onSwitch != null) onSwitch.accept(event);
            }
        }
        throw last == null
                ? new ProviderException(ProviderException.FailureKind.UNKNOWN, "No model could answer")
                : last;
    }

    public record Result(ModelTarget used, boolean switched, List<SwitchEvent> events) {}

    public static String describe(List<ModelTarget> targets) {
        return targets.stream().map(ModelTarget::displayName)
                .reduce((a, b) -> a + " → " + b).orElse("");
    }

    public static ModelTarget fromProviderFactory(ProviderFactory factory, String spec) {
        return ModelTarget.parse(spec, null);
    }
}
