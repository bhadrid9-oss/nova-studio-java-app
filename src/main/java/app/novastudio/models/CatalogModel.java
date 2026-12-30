package app.novastudio.models;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record CatalogModel(
        String tag,
        String name,
        @JsonProperty("paramsB") double paramsB,
        long diskMb,
        long ramMb,
        String license,
        String licenseUrl,
        String notes,
        boolean recommended
) {
    public CatalogModel {
        if (tag == null || tag.isBlank()) throw new IllegalArgumentException("Catalog model needs an Ollama tag");
        if (name == null || name.isBlank()) name = tag;
        if (license == null || license.isBlank()) license = "Unknown — check the model page";
        if (notes == null) notes = "";
    }

    public long effectiveRamMb() {
        if (ramMb > 0) return ramMb;
        return (long) (diskMb * 1.18) + 400;
    }

    public String shortLicense() {
        String l = license == null ? "" : license;
        if (l.length() > 34) return l.substring(0, 31) + "…";
        return l;
    }

    public int paramsPercent() {
        return (int) Math.round(paramsB * 10);
    }
}
