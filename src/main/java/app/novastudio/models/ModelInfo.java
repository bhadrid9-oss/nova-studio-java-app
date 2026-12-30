package app.novastudio.models;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Locale;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ModelInfo(
        String name,
        long sizeMb,
        double paramsB,
        String parameterSize,
        String quantization,
        String family,
        String licenseName,
        String licenseText,
        String modifiedAt,
        String digest
) {
    public ModelInfo {
        if (name == null) name = "";
        if (parameterSize == null) parameterSize = "";
        if (quantization == null) quantization = "";
        if (family == null) family = "";
        if (licenseName == null || licenseName.isBlank()) licenseName = "Unknown — check the model page";
        if (licenseText == null) licenseText = "";
        if (modifiedAt == null) modifiedAt = "";
        if (digest == null) digest = "";
    }

    public long estimatedRamMb() {
        return Math.round(sizeMb * 1.18) + 350;
    }

    public String shortLicense() {
        return licenseName.length() > 34 ? licenseName.substring(0, 31) + "…" : licenseName;
    }

    public static String detectLicenseName(String text, String family) {
        if (text == null) text = "";
        String lower = (text + " " + family).toLowerCase(Locale.ROOT);
        if (lower.contains("apache license")) return "Apache-2.0";
        if (lower.contains("mit license") || lower.contains("permission is hereby granted, free of charge")) return "MIT";
        if (lower.contains("gemma")) return "Gemma Terms of Use";
        if (lower.contains("llama 3") || lower.contains("llama3")) return "Llama Community License";
        if (lower.contains("mozilla public license")) return "MPL-2.0";
        if (lower.contains("bsd")) return "BSD";
        if (lower.contains("cc-by")) return "Creative Commons";
        return "See model license";
    }
}
