package app.novastudio.models;

import app.novastudio.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Editable Ollama tag catalog. The bundled resource seeds
 * {@code ~/NovaStudio/models.json}; the user file is authoritative afterwards.
 */
public final class ModelCatalog {
    private static final Logger log = LoggerFactory.getLogger(ModelCatalog.class);
    private static final Pattern PARAMS = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*b(?:\\b|:)");
    private static final String RESOURCE = "/models.json";

    private final Path file;
    private List<CatalogModel> models = List.of();

    public ModelCatalog(Path file) { this.file = file; }

    public synchronized List<CatalogModel> models() { return List.copyOf(models); }

    public synchronized void load() {
        try {
            if (!Files.exists(file)) {
                try (InputStream in = ModelCatalog.class.getResourceAsStream(RESOURCE)) {
                    if (in == null) throw new IOException("Bundled models.json missing");
                    Files.createDirectories(file.getParent());
                    Files.copy(in, file);
                }
            }
            parse(Files.readString(file));
        } catch (Exception e) {
            log.warn("Cannot read {}; using bundled catalog: {}", file, e.toString());
            try (InputStream in = ModelCatalog.class.getResourceAsStream(RESOURCE)) {
                parse(new String(in == null ? new byte[0] : in.readAllBytes()));
            } catch (Exception fatal) {
                log.error("Bundled catalog unreadable", fatal);
                models = List.of();
            }
        }
    }

    private void parse(String json) throws IOException {
        JsonNode root = Json.MAPPER.readTree(json);
        JsonNode array = root.isArray() ? root : root.path("models");
        List<CatalogModel> parsed = new ArrayList<>();
        if (array.isArray()) {
            for (JsonNode node : array) {
                try {
                    parsed.add(Json.MAPPER.treeToValue(node, CatalogModel.class));
                } catch (Exception e) {
                    log.warn("Skipping invalid catalog entry: {}", node, e);
                }
            }
        }
        parsed.sort(Comparator.comparingDouble(CatalogModel::paramsB));
        models = List.copyOf(parsed);
    }

    public synchronized Optional<CatalogModel> find(String tag) {
        if (tag == null) return Optional.empty();
        return models.stream().filter(m -> m.tag().equalsIgnoreCase(tag)).findFirst();
    }

    public synchronized void save() {
        ObjectNode root = Json.object();
        root.put("version", 1);
        root.put("note", "Editable catalog of Ollama tags. Installed sizes from Ollama take precedence.");
        ArrayNode arr = root.putArray("models");
        for (CatalogModel model : models) arr.add(Json.MAPPER.valueToTree(model));
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, Json.writePretty(root));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot save " + file, e);
        }
    }

    public synchronized CatalogModel addCustom(String rawTag) {
        String tag = rawTag == null ? "" : rawTag.trim();
        if (tag.isBlank()) throw new IllegalArgumentException("Model tag is empty");
        if (find(tag).isPresent()) return find(tag).orElseThrow();
        double params = guessParams(tag);
        long disk = Math.round(params * 700 + 120);
        CatalogModel model = new CatalogModel(tag, prettyName(tag), params, disk,
                Math.round(disk * 1.2 + 420), "Unknown — check the model page",
                "https://ollama.com/library/" + tag.split(":")[0], "Added by you.", false);
        List<CatalogModel> next = new ArrayList<>(models);
        next.add(model);
        next.sort(Comparator.comparingDouble(CatalogModel::paramsB));
        models = List.copyOf(next);
        save();
        return model;
    }

    public synchronized void remove(String tag) {
        List<CatalogModel> next = new ArrayList<>(models);
        next.removeIf(m -> m.tag().equalsIgnoreCase(tag));
        models = List.copyOf(next);
        save();
    }

    /** Best starter: largest comfortable model, else the smallest one available. */
    public Optional<CatalogModel> suggest(HardwareInfo hw, Collection<String> installedTags) {
        List<CatalogModel> fitting = models.stream()
                .filter(m -> FitCalculator.evaluate(m, hw).level() == FitLevel.FITS)
                .sorted(Comparator.comparingDouble(CatalogModel::paramsB).reversed())
                .toList();
        if (!fitting.isEmpty()) {
            return fitting.stream().filter(m -> installedTags.contains(m.tag())).findFirst()
                    .or(() -> fitting.stream().filter(CatalogModel::recommended).findFirst())
                    .or(() -> Optional.of(fitting.getFirst()));
        }
        return models.stream().min(Comparator.comparingLong(CatalogModel::effectiveRamMb));
    }

    private static double guessParams(String tag) {
        Matcher m = PARAMS.matcher(tag.toLowerCase(Locale.ROOT));
        double best = 1.0;
        while (m.find()) {
            try {
                double value = Double.parseDouble(m.group(1));
                if (value > 0.1 && value < 100) best = value;
            } catch (NumberFormatException ignored) {}
        }
        return best;
    }

    private static String prettyName(String tag) {
        String base = tag;
        String quant = "";
        int colon = tag.indexOf(':');
        if (colon > 0) {
            base = tag.substring(0, colon);
            quant = tag.substring(colon + 1);
        }
        base = base.replace('-', ' ').replace('_', ' ');
        StringBuilder sb = new StringBuilder();
        for (String w : base.split("\\s+")) {
            if (w.isBlank()) continue;
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');
        }
        if (!quant.isBlank()) sb.append('(').append(quant).append(')');
        return sb.toString().trim();
    }
}
