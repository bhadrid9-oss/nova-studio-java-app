package app.novastudio.ui;

import app.novastudio.util.AppSettings;
import javafx.scene.Scene;

import java.util.Objects;

/** Theme, fonts and small shared style helpers. */
public final class Ui {
    private Ui() {}

    /** Registers the bundled Inter and JetBrains Mono faces so CSS family names resolve. */
    public static void loadFonts() {
        String[] faces = {
                "Inter-Regular.ttf", "Inter-Medium.ttf", "Inter-SemiBold.ttf",
                "Inter-Bold.ttf", "Inter-Italic.ttf",
                "JetBrainsMono-Regular.ttf", "JetBrainsMono-Medium.ttf", "JetBrainsMono-Bold.ttf"
        };
        for (String face : faces) {
            try (var in = Ui.class.getResourceAsStream("/fonts/" + face)) {
                if (in != null) javafx.scene.text.Font.loadFont(in, 13);
            } catch (Exception ignored) {}
        }
    }

    public static void applyTheme(Scene scene, AppSettings settings) {
        Objects.requireNonNull(scene, "scene");
        scene.getStylesheets().clear();
        String css = settings.darkTheme()
                ? "/app/novastudio/ui/theme-dark.css"
                : "/app/novastudio/ui/theme-light.css";
        var url = Ui.class.getResource(css);
        if (url != null) scene.getStylesheets().add(url.toExternalForm());
        scene.getRoot().getStyleClass().removeAll("theme-dark", "theme-light");
        scene.getRoot().getStyleClass().add(settings.darkTheme() ? "theme-dark" : "theme-light");
    }

    public static void toggleTheme(Scene scene, AppSettings settings) {
        settings.setTheme(settings.darkTheme() ? "light" : "dark");
        applyTheme(scene, settings);
    }

    public static void style(javafx.scene.Node node, String... classes) {
        node.getStyleClass().addAll(classes);
    }

    public static javafx.scene.control.Label label(String text, String... classes) {
        var label = new javafx.scene.control.Label(text);
        label.getStyleClass().addAll(classes);
        return label;
    }

    public static javafx.scene.control.Button button(String text, String... classes) {
        var button = new javafx.scene.control.Button(text);
        button.getStyleClass().addAll(classes);
        return button;
    }

    public static javafx.scene.layout.Region spacer() {
        var region = new javafx.scene.layout.Region();
        javafx.scene.layout.HBox.setHgrow(region, javafx.scene.layout.Priority.ALWAYS);
        return region;
    }

    public static String humanMb(long mb) {
        if (mb < 1024) return mb + " MB";
        return String.format(java.util.Locale.ROOT, "%.1f GB", mb / 1024.0);
    }

    public static javafx.scene.control.Tooltip tip(String text) {
        var tip = new javafx.scene.control.Tooltip(text);
        tip.setWrapText(true);
        tip.setMaxWidth(360);
        return tip;
    }
}
