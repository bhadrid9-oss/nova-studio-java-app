package app.novastudio.models;

import java.util.Locale;

public enum FitLevel {
    FITS("✅ Fits"),
    TIGHT("⚠️ Tight"),
    TOO_BIG("❌ Too big");

    private final String label;

    FitLevel(String label) { this.label = label; }

    public String label() { return label; }

    public String cssClass() {
        return switch (this) {
            case FITS -> "fit-fits";
            case TIGHT -> "fit-tight";
            case TOO_BIG -> "fit-too-big";
        };
    }

    public String description() {
        return switch (this) {
            case FITS -> "Comfortable on this machine";
            case TIGHT -> "Squeezes RAM; close other heavy apps";
            case TOO_BIG -> "Exceeds safe free memory; download is allowed but loading will warn";
        };
    }
}
