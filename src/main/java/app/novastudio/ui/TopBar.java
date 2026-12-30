package app.novastudio.ui;

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/** Top bar: identity, live CPU/RAM, Ollama health, theme and the palette. */
public final class TopBar {
    private final AppContext ctx;
    private final HBox root = new HBox(14);
    private final Label cpuLabel = Ui.label("CPU 0%", "dim");
    private final Label ramLabel = Ui.label("RAM 0%", "dim");
    private final ProgressBar cpuBar = new ProgressBar(0);
    private final ProgressBar ramBar = new ProgressBar(0);
    private final Label ollama = Ui.label("Ollama", "badge", "badge-muted");
    private final Label context = Ui.label("Studio", "muted");
    private Runnable onToggleTheme = () -> {};
    private Runnable onPalette = () -> {};
    private Timeline timeline;
    private long lastOllamaCheck;

    public TopBar(AppContext ctx) {
        this.ctx = ctx;
        root.getStyleClass().add("top-bar");
        root.setAlignment(Pos.CENTER_LEFT);
        root.setPadding(new Insets(11, 18, 11, 18));

        Label brand = Ui.label("Nova Studio", "section-title");
        brand.setStyle("-fx-font-size: 12px;");
        Label divider = Ui.label("·", "dim");
        context.getStyleClass().add("subtitle");

        cpuBar.setPrefWidth(66);
        ramBar.setPrefWidth(66);
        VBox cpu = meter("CPU", cpuLabel, cpuBar);
        VBox ram = meter("RAM", ramLabel, ramBar);
        HBox stats = new HBox(16, cpu, ram);
        stats.setAlignment(Pos.CENTER_RIGHT);

        Button theme = Ui.button("Theme", "ghost-button");
        theme.setOnAction(e -> onToggleTheme.run());
        theme.setTooltip(Ui.tip("Switch between the dark and light themes"));
        Button palette = Ui.button("Ctrl K", "ghost-button");
        palette.setOnAction(e -> onPalette.run());
        palette.setTooltip(Ui.tip("Command palette"));

        root.getChildren().addAll(brand, divider, context, Ui.spacer(), ollama, stats, theme, palette);
        ollama.setTooltip(Ui.tip("Ollama runs locally; Nova Studio only talks to " + ctx.settings().normalizedOllamaUrl()));

        refreshStats();
        timeline = new Timeline(new KeyFrame(Duration.seconds(2), e -> refreshStats()));
        timeline.setCycleCount(Timeline.INDEFINITE);
        timeline.play();
        refreshOllama();
    }

    public Region root() { return root; }
    public void setOnToggleTheme(Runnable action) { if (action != null) this.onToggleTheme = action; }
    public void setOnPalette(Runnable action) { if (action != null) this.onPalette = action; }
    public void setContext(String text) { context.setText(text == null ? "Studio" : text); }
    public void stop() { if (timeline != null) timeline.stop(); }

    private VBox meter(String name, Label value, ProgressBar bar) {
        bar.getStyleClass().add("meter-bar");
        bar.setPrefHeight(5);
        bar.setMinHeight(5);
        bar.setMaxHeight(5);
        Label title = Ui.label(name, "dim");
        title.setStyle("-fx-font-size: 9px;");
        value.setStyle("-fx-font-size: 9px;");
        VBox box = new VBox(1, new HBox(5, title, value), bar);
        box.setMinWidth(96);
        return box;
    }

    private void refreshStats() {
        SystemStats.Snapshot stats = SystemStats.read();
        double cpu = stats.cpuPercent() / 100.0;
        double ram = stats.usedPercent() / 100.0;
        cpuBar.setProgress(cpu);
        ramBar.setProgress(ram);
        cpuLabel.setText("CPU " + stats.cpuPercentRounded() + "%");
        ramLabel.setText("RAM " + stats.usedPercent() + "%");
        cpuBar.getStyleClass().removeAll("meter-bar-warn", "meter-bar-danger");
        ramBar.getStyleClass().removeAll("meter-bar-warn", "meter-bar-danger");
        if (cpu > 0.85) cpuBar.getStyleClass().add("meter-bar-danger");
        else if (cpu > 0.6) cpuBar.getStyleClass().add("meter-bar-warn");
        if (ram > 0.88) ramBar.getStyleClass().add("meter-bar-danger");
        else if (ram > 0.7) ramBar.getStyleClass().add("meter-bar-warn");

        String tooltip = stats.usedMb() + " MB used of " + stats.totalMb() + " MB · load "
                + String.format(java.util.Locale.ROOT, "%.2f", stats.load1()) + " · "
                + ctx.hardware().cores() + " cores · " + ctx.hardware().gpuName();
        Tooltip.install(ramBar, Ui.tip(tooltip));

        if (System.currentTimeMillis() - lastOllamaCheck > 20_000) refreshOllama();
    }

    private void refreshOllama() {
        lastOllamaCheck = System.currentTimeMillis();
        Thread.ofVirtual().start(() -> {
            boolean up = ctx.ollama().reachable();
            Platform.runLater(() -> {
                if (up) {
                    ollama.setText("Ollama · local");
                    ollama.getStyleClass().removeAll("badge-muted", "badge-danger");
                    ollama.getStyleClass().add("badge-success");
                } else {
                    ollama.setText("Ollama · offline");
                    ollama.getStyleClass().removeAll("badge-muted", "badge-success");
                    ollama.getStyleClass().add("badge-danger");
                    ollama.setTooltip(Ui.tip("Ollama is not answering at " + ctx.settings().normalizedOllamaUrl()
                            + ". Install it from ollama.com, then run: ollama serve"));
                }
            });
        });
    }

    private static final class Tooltip {
        static void install(javafx.scene.Node node, javafx.scene.control.Tooltip tooltip) {
            javafx.scene.control.Tooltip.install(node, tooltip);
        }
    }
}
