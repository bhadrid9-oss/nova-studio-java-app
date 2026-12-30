package app.novastudio.ui;

import app.novastudio.bots.Bot;
import app.novastudio.connectors.AntigravityConnector;
import app.novastudio.connectors.Connector;
import app.novastudio.connectors.VSCodeConnector;
import app.novastudio.connectors.gmail.GmailConnector;
import app.novastudio.memory.MemoryEntry;
import app.novastudio.models.CatalogModel;
import app.novastudio.models.FitCalculator;
import app.novastudio.models.FitLevel;
import app.novastudio.models.ModelInfo;
import app.novastudio.models.OpenAiCompatibleProvider;
import app.novastudio.models.PullProgress;
import app.novastudio.util.AppSettings;
import app.novastudio.util.Strings;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.PasswordField;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.awt.Desktop;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** Right dock: activity, memory, workspace, models, connectors and setup. */
public final class RightPanel {
    private final AppContext ctx;
    private final TabPane tabs = new TabPane();
    private final VBox activityBox = new VBox(5);
    private final TextArea memoryArea = new TextArea();
    private final ListView<String> fileList = new ListView<>();
    private final TextArea filePreview = new TextArea();
    private final Label filePath = Ui.label(".", "dim");
    private final VBox modelsBox = new VBox(8);
    private final VBox connectorsBox = new VBox(8);
    private final TextField pullTag = new TextField("llama3.2:3b");
    private final ProgressBar pullProgress = new ProgressBar(0);
    private final Label pullStatus = Ui.label("", "dim");
    private final AtomicBoolean pulling = new AtomicBoolean(false);
    private final VBox settingsBox = new VBox(10);

    private Bot bot;
    private Consumer<Bot> onBotUpdated = b -> {};

    public RightPanel(AppContext ctx) {
        this.ctx = ctx;
        tabs.getStyleClass().add("tab-pane");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().addAll(
                new Tab("Log", scroll(activityBox)),
                new Tab("Memory", memoryTab()),
                new Tab("Files", filesTab()),
                new Tab("Models", modelsTab()),
                new Tab("Links", connectorsTab()),
                new Tab("Setup", settingsTab()));
        tabs.getSelectionModel().select(0);
        tabs.getSelectionModel().selectedIndexProperty().addListener((obs, old, index) -> {
            int tab = index == null ? 0 : index.intValue();
            switch (tab) {
                case 1 -> refreshMemory();
                case 2 -> refreshFiles();
                case 3 -> refreshModels();
                case 4 -> refreshConnectors();
                default -> {}
            }
        });
        buildSettings();
    }

    public Region root() {
        VBox box = new VBox(tabs);
        box.getStyleClass().add("right-panel");
        box.setPrefWidth(370);
        box.setMinWidth(320);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        return box;
    }

    public void setOnBotUpdated(Consumer<Bot> action) { if (action != null) this.onBotUpdated = action; }

    public void setBot(Bot bot) {
        this.bot = bot;
        refreshMemory();
        refreshFiles();
        refreshConnectors();
    }

    public void addActivity(String line) {
        if (line == null || line.isBlank()) return;
        if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> addActivity(line)); return; }
        Label entry = new Label(line);
        entry.setWrapText(true);
        entry.getStyleClass().add("label");
        entry.setStyle("-fx-font-size: 11px;");
        entry.setPadding(new Insets(4, 6, 4, 6));
        activityBox.getChildren().add(entry);
        if (activityBox.getChildren().size() > 400) activityBox.getChildren().removeFirst();
    }

    public void refreshAll() {
        refreshMemory();
        refreshFiles();
        refreshConnectors();
        refreshModels();
    }

    public void focusTab(int index) {
        if (index >= 0 && index < tabs.getTabs().size()) tabs.getSelectionModel().select(index);
    }

    // ------------------------------------------------------------------ memory

    private Node memoryTab() {
        VBox box = new VBox(8);
        Button refresh = Ui.button("Refresh", "ghost-button");
        refresh.setOnAction(e -> refreshMemory());
        Label title = Ui.label("Append-only log", "section-title");
        HBox header = new HBox(8, title, Ui.spacer(), refresh);
        header.setAlignment(Pos.CENTER_LEFT);
        memoryArea.setEditable(false);
        memoryArea.setWrapText(true);
        memoryArea.getStyleClass().add("terminal-output");
        VBox.setVgrow(memoryArea, Priority.ALWAYS);
        box.getChildren().addAll(header, memoryArea);
        box.setPadding(new Insets(6, 2, 2, 2));
        return box;
    }

    private void refreshMemory() {
        if (bot == null) { memoryArea.setText("Select a bot to see its memory."); return; }
        try {
            memoryArea.setText(ctx.memory().readAll(bot));
        } catch (Exception e) {
            memoryArea.setText("Cannot read memory: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ files

    private Node filesTab() {
        VBox box = new VBox(8);
        Button refresh = Ui.button("Refresh", "ghost-button");
        refresh.setOnAction(e -> refreshFiles());
        Button open = Ui.button("Open folder", "ghost-button");
        open.setOnAction(e -> openFolder());
        HBox header = new HBox(8, filePath, Ui.spacer(), refresh, open);
        header.setAlignment(Pos.CENTER_LEFT);
        fileList.setPrefHeight(190);
        fileList.setCellFactory(view -> new javafx.scene.control.ListCell<>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                if (!empty && item != null) {
                    setStyle(item.endsWith("/") ? "-fx-font-weight: bold;" : "");
                }
            }
        });
        fileList.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> previewFile(selected));
        filePreview.setEditable(false);
        filePreview.setWrapText(false);
        filePreview.getStyleClass().add("terminal-output");
        VBox.setVgrow(filePreview, Priority.ALWAYS);
        VBox.setVgrow(fileList, Priority.ALWAYS);
        box.getChildren().addAll(header, fileList, filePreview);
        box.setPadding(new Insets(6, 2, 2, 2));
        return box;
    }

    private void refreshFiles() {
        if (bot == null) {
            fileList.getItems().setAll("Select a bot first");
            filePreview.clear();
            return;
        }
        Path workspace = ctx.workspaces().workspace(bot);
        filePath.setText("workspace/");
        Thread.ofVirtual().start(() -> {
            List<String> entries = new ArrayList<>();
            try {
                Files.createDirectories(workspace);
                try (Stream<Path> stream = Files.walk(workspace, 6)) {
                    stream.sorted().limit(500).forEach(path -> {
                        String rel = workspace.relativize(path).toString();
                        if (rel.isEmpty()) return;
                        entries.add(Files.isDirectory(path) ? rel + "/" : rel);
                    });
                }
            } catch (Exception e) {
                entries.add("Cannot list workspace: " + e.getMessage());
            }
            Platform.runLater(() -> fileList.getItems().setAll(entries));
        });
    }

    private void previewFile(String relative) {
        if (bot == null || relative == null || relative.endsWith("/") || relative.startsWith("Cannot")) {
            filePreview.clear();
            return;
        }
        try {
            Path file = app.novastudio.sandbox.SandboxPaths.resolve(
                    ctx.workspaces().workspace(bot), relative);
            if (!Files.isRegularFile(file)) { filePreview.setText("(not a file)"); return; }
            long size = Files.size(file);
            if (size > 400_000) { filePreview.setText("File is " + size + " bytes; open it in an editor."); return; }
            String text = Files.readString(file);
            filePreview.setText(text.contains("\0") ? "(binary file)" : text);
        } catch (Exception e) {
            filePreview.setText("Cannot read: " + e.getMessage());
        }
    }

    private void openFolder() {
        if (bot == null) return;
        try {
            Path workspace = ctx.workspaces().workspace(bot);
            Files.createDirectories(workspace);
            openInDesktop(workspace.toFile());
        } catch (Exception e) {
            DialogApprovals.error("Cannot open folder", e);
        }
    }

    /**
     * Opens a file/folder with the desktop's default handler OFF the JavaFX
     * thread. {@code Desktop.open} can block indefinitely in a native desktop
     * call (e.g. {@code gnome_url_show} under KDE/Wayland), which would freeze
     * every click in the app if run on the FX thread.
     */
    private void openInDesktop(java.io.File target) {
        Thread.ofVirtual().name("open-desktop").start(() -> {
            try {
                if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(target);
            } catch (Exception ex) {
                Platform.runLater(() -> DialogApprovals.error("Cannot open " + target.getName(), ex));
            }
        });
    }

    // ------------------------------------------------------------------ models

    private Node modelsTab() {
        VBox box = new VBox(8);
        Button refresh = Ui.button("Refresh", "ghost-button");
        refresh.setOnAction(e -> refreshModels());
        HBox header = new HBox(8, Ui.label("Installed via Ollama", "section-title"), Ui.spacer(), refresh);
        header.setAlignment(Pos.CENTER_LEFT);

        HBox pullRow = new HBox(6);
        pullTag.setPromptText("model tag, e.g. qwen2.5:1.5b");
        HBox.setHgrow(pullTag, Priority.ALWAYS);
        Button pull = Ui.button("Pull", "primary-button");
        pull.setOnAction(e -> pullModel());
        pullRow.getChildren().addAll(pullTag, pull);
        pullProgress.setMaxWidth(Double.MAX_VALUE);
        pullProgress.setVisible(false);
        pullProgress.setManaged(false);

        ScrollPane scroll = new ScrollPane(modelsBox);
        scroll.setFitToWidth(true);
        scroll.setPrefHeight(430);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        box.getChildren().addAll(header, pullRow, pullStatus, pullProgress, scroll);
        box.setPadding(new Insets(6, 2, 2, 2));
        return box;
    }

    private void refreshModels() {
        modelsBox.getChildren().setAll(Ui.label("Reading installed models…", "muted"));
        Thread.ofVirtual().start(() -> {
            try {
                List<ModelInfo> installed = ctx.modelManager().installed();
                Platform.runLater(() -> renderModels(installed));
            } catch (Exception e) {
                Platform.runLater(() -> modelsBox.getChildren().setAll(
                        Ui.label("Ollama is not reachable at " + ctx.settings().normalizedOllamaUrl(), "muted"),
                        Ui.label(e.getMessage() == null ? "" : e.getMessage(), "dim")));
            }
        });
    }

    private void renderModels(List<ModelInfo> installed) {
        modelsBox.getChildren().clear();
        if (installed.isEmpty()) {
            modelsBox.getChildren().add(Ui.label("No models installed. Pull one below, or install Ollama first.", "muted"));
        }
        for (ModelInfo info : installed) {
            modelsBox.getChildren().add(modelCard(info));
        }
        List<CatalogModel> suggestions = ctx.catalog().models().stream()
                .filter(m -> installed.stream().noneMatch(i -> i.name().equalsIgnoreCase(m.tag())))
                .filter(m -> FitCalculator.evaluate(m, ctx.hardware()).level() != FitLevel.TOO_BIG)
                .limit(6)
                .toList();
        if (!suggestions.isEmpty()) {
            modelsBox.getChildren().add(Ui.label("Suggested for this machine", "section-title"));
            for (CatalogModel suggested : suggestions) modelsBox.getChildren().add(catalogCard(suggested));
        }
    }

    private Node modelCard(ModelInfo info) {
        FitCalculator.FitResult fit = FitCalculator.evaluate(info, ctx.hardware());
        Label name = Ui.label(info.name(), "label");
        name.setStyle("-fx-font-weight: 600;");
        Label meta = Ui.label(Strings.humanMb(info.sizeMb()) + " · " + info.parameterSize()
                + (info.quantization().isBlank() ? "" : " · " + info.quantization()), "dim");
        Label license = Ui.label(info.shortLicense(), "badge", "badge-muted");
        license.setTooltip(Ui.tip(info.licenseText().isBlank() ? "License not reported by the model"
                : Strings.truncate(info.licenseText(), 600)));
        Label fitBadge = Ui.label(fit.level().label(), "badge", fitClass(fit.level()));
        HBox top = new HBox(6, name, fitBadge, Ui.spacer(), license);
        top.setAlignment(Pos.CENTER_LEFT);
        Label detail = Ui.label(fit.message() + " · est. "
                + FitCalculator.estimateTokensPerSecond(info.paramsB() == 0 ? 3 : info.paramsB(), ctx.hardware())
                + " tok/s", "dim");
        detail.setWrapText(true);

        Button use = Ui.button(isCurrent(info.name()) ? "In use" : "Use", "ghost-button");
        use.setDisable(isCurrent(info.name()) || bot == null);
        use.setOnAction(e -> {
            Bot updated = bot.withModel("ollama:" + info.name());
            ctx.bots().save(updated);
            ctx.workspaces().writeConfig(updated);
            bot = updated;
            onBotUpdated.accept(updated);
            refreshModels();
        });
        HBox actions = new HBox(6, use, Ui.spacer());
        actions.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(5, top, meta, detail, actions);
        card.getStyleClass().add("card");
        card.setPadding(new Insets(10));
        return card;
    }

    private Node catalogCard(CatalogModel model) {
        FitCalculator.FitResult fit = FitCalculator.evaluate(model, ctx.hardware());
        Label name = Ui.label(model.name(), "label");
        name.setStyle("-fx-font-weight: 600;");
        Label fitBadge = Ui.label(fit.level().label(), "badge", fitClass(fit.level()));
        Label meta = Ui.label(model.tag() + " · " + Strings.humanMb(model.diskMb()) + " disk · " + model.license(), "dim");
        meta.setWrapText(true);
        HBox top = new HBox(6, name, fitBadge, Ui.spacer());
        top.setAlignment(Pos.CENTER_LEFT);
        Button download = Ui.button("Pull", "ghost-button");
        download.setOnAction(e -> {
            pullTag.setText(model.tag());
            pullModel();
        });
        VBox card = new VBox(4, top, meta, download);
        card.getStyleClass().add("card");
        card.setPadding(new Insets(9));
        return card;
    }

    private void pullModel() {
        String tag = pullTag.getText() == null ? "" : pullTag.getText().trim();
        if (tag.isBlank() || pulling.getAndSet(true)) return;
        pullProgress.setVisible(true);
        pullProgress.setManaged(true);
        pullProgress.setProgress(-1);
        pullStatus.setText("Pulling " + tag + "…");
        Thread.ofVirtual().start(() -> {
            try {
                ctx.modelManager().pull(tag, progress -> Platform.runLater(() -> showPull(progress)),
                        () -> false);
                Platform.runLater(() -> {
                    pullStatus.setText("Installed " + tag);
                    pullProgress.setProgress(1);
                    pulling.set(false);
                    refreshModels();
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    pullStatus.setText("Pull failed: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                    pullProgress.setVisible(false);
                    pullProgress.setManaged(false);
                    pulling.set(false);
                });
            }
        });
    }

    private void showPull(PullProgress progress) {
        if (progress == null) return;
        pullStatus.setText(progress.human());
        double percent = progress.percent();
        pullProgress.setProgress(percent < 0 ? -1 : percent);
    }

    // ------------------------------------------------------------------ connectors

    private Node connectorsTab() {
        VBox box = new VBox(8);
        Button reload = Ui.button("Reload MCP", "ghost-button");
        reload.setOnAction(e -> {
            ctx.connectors().reloadMcp();
            refreshConnectors();
            addActivity("mcp · configuration reloaded");
        });
        Button openConfig = Ui.button("Edit mcp.json", "ghost-button");
        openConfig.setOnAction(e -> {
            try {
                Path file = ctx.connectors().mcpConfigFile();
                Files.createDirectories(file.getParent());
                if (!Files.exists(file)) Files.writeString(file, "{\"servers\": []}\n");
                openInDesktop(file.toFile());
            } catch (Exception ex) { DialogApprovals.error("Cannot open mcp.json", ex); }
        });
        HBox header = new HBox(6, Ui.label("Opt-in bridges", "section-title"), Ui.spacer(), reload, openConfig);
        header.setAlignment(Pos.CENTER_LEFT);
        Label note = Ui.label("Each connector is granted per bot. Sensitive actions ask unless the bot has auto-approve on.", "dim");
        note.setWrapText(true);
        ScrollPane scroll = new ScrollPane(connectorsBox);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        box.getChildren().addAll(header, note, scroll);
        box.setPadding(new Insets(6, 2, 2, 2));
        return box;
    }

    private void refreshConnectors() {
        connectorsBox.getChildren().clear();
        for (Connector connector : ctx.connectors().all()) {
            if (connector instanceof VSCodeConnector vscode) {
                // Probe off the FX thread; re-render this tab once the result is known.
                vscode.refreshWhenStale(() -> Platform.runLater(this::refreshConnectors));
            }
        }
        for (Connector connector : ctx.connectors().all()) {
            boolean available = connector.isAvailable();
            boolean stub = connector instanceof AntigravityConnector;
            String stateText = stub ? "Not available yet" : available ? "available" : "not installed";
            if (connector instanceof VSCodeConnector && !available) stateText = "not running";
            Label name = Ui.label(connector.displayName(), "label");
            name.setStyle("-fx-font-weight: 600;");
            Label state = Ui.label(stateText,
                    "badge", available ? "badge-success" : "badge-muted");
            HBox top = new HBox(6, name, Ui.spacer(), state);
            top.setAlignment(Pos.CENTER_LEFT);
            Label desc = Ui.label(connector.description(), "dim");
            desc.setWrapText(true);

            CheckBox enabled = new CheckBox(stub ? "Not available yet" : "Enabled for this bot");
            enabled.setDisable(bot == null || !available);
            boolean on = bot != null && bot.connectors().contains(connector.id());
            enabled.setSelected(on && available);
            if (!stub) {
                enabled.setOnAction(e -> toggleConnector(connector, enabled.isSelected()));
            }

            VBox card = new VBox(4, top, desc);
            if (connector instanceof VSCodeConnector && !available) {
                Label hint = Ui.label("Install the companion extension: run scripts/install-vscode-bridge.sh, "
                        + "reload VS Code, then click Reload MCP.", "dim");
                hint.setWrapText(true);
                card.getChildren().add(hint);
            }
            HBox actions = new HBox(6, enabled);
            if (connector instanceof GmailConnector gmail) {
                Button auth = Ui.button(connector.isAuthenticated() ? "Re-authorize" : "Connect Gmail", "ghost-button");
                auth.setOnAction(e -> authorizeGmail(gmail));
                actions.getChildren().add(auth);
            }
            card.getChildren().add(actions);
            card.getStyleClass().add("card");
            card.setPadding(new Insets(9));
            connectorsBox.getChildren().add(card);
        }
    }

    private void toggleConnector(Connector connector, boolean enabled) {
        if (bot == null) return;
        List<String> granted = new ArrayList<>(bot.connectors());
        if (enabled && !granted.contains(connector.id())) granted.add(connector.id());
        if (!enabled) granted.remove(connector.id());
        Bot updated = bot.withConnectors(granted);
        ctx.bots().save(updated);
        ctx.workspaces().writeConfig(updated);
        bot = updated;
        onBotUpdated.accept(updated);
        addActivity((enabled ? "granted " : "revoked ") + connector.id());
    }

    private void authorizeGmail(GmailConnector gmail) {
        if (ctx.settings().gmailClientId().isBlank()) {
            DialogApprovals.info("Gmail setup", "Add your Google OAuth client ID and client secret in Setup first. "
                    + "Create a Desktop OAuth client, enable the Gmail API, and paste both in Setup.");
            focusTab(5);
            return;
        }
        addActivity("gmail · opening browser for consent");
        Thread.ofVirtual().start(() -> {
            try {
                gmail.authenticate();
                Platform.runLater(() -> {
                    addActivity("gmail · connected");
                    refreshConnectors();
                });
            } catch (Exception e) {
                Platform.runLater(() -> DialogApprovals.error("Gmail authorization failed", e));
            }
        });
    }

    // ------------------------------------------------------------------ settings

    private Node settingsTab() {
        ScrollPane scroll = new ScrollPane(settingsBox);
        scroll.setFitToWidth(true);
        VBox box = new VBox(scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        box.setPadding(new Insets(6, 2, 2, 2));
        return box;
    }

    private void buildSettings() {
        TextField ollamaUrl = new TextField(ctx.settings().ollamaUrl());
        TextField defaultModel = new TextField(ctx.settings().defaultModel());
        Spinner<Integer> idle = new Spinner<>(1, 240, ctx.settings().idleUnloadMinutes());
        Spinner<Integer> maxSteps = new Spinner<>(1, 30, ctx.settings().defaultMaxSteps());
        ChoiceBox<String> sandbox = new ChoiceBox<>();
        sandbox.getItems().addAll("auto", "bwrap", "podman", "local");
        sandbox.setValue(ctx.settings().sandboxKind());
        CheckBox autoApprove = new CheckBox("Auto-approve risky actions for new bots");
        autoApprove.setSelected(ctx.settings().autoApproveDefault());
        TextField gmailClientId = new TextField(ctx.settings().gmailClientId());
        gmailClientId.setPromptText("Google OAuth client ID");
        PasswordField gmailClientSecret = new PasswordField();
        gmailClientSecret.setPromptText("Gmail OAuth client secret — leave blank to keep stored");
        Label gmailSecretStatus = Ui.label("checking…", "dim");
        Button clearGmailSecret = Ui.button("Clear secret", "ghost-button");

        java.util.List<Runnable> remoteSaveActions = new java.util.ArrayList<>();

        refreshSecretStatus(gmailSecretStatus, AppSettings.GMAIL_CLIENT_SECRET,
                "Client secret stored", "No client secret stored");
        remoteSaveActions.add(() -> {
            String secret = gmailClientSecret.getText();
            if (secret != null && !secret.isBlank()) {
                String trimmed = secret.trim();
                Thread.ofVirtual().name("gmail-secret-save").start(() -> {
                    try {
                        ctx.secrets().put(AppSettings.GMAIL_CLIENT_SECRET, trimmed);
                        Platform.runLater(() -> {
                            addActivity("gmail · OAuth client secret saved (" + ctx.secrets().backend() + ")");
                            gmailClientSecret.clear();
                            refreshSecretStatus(gmailSecretStatus, AppSettings.GMAIL_CLIENT_SECRET,
                                    "Client secret stored", "No client secret stored");
                        });
                    } catch (Exception ex) {
                        Platform.runLater(() -> DialogApprovals.error(
                                "Cannot store the Gmail client secret", ex));
                    }
                });
            } else {
                refreshSecretStatus(gmailSecretStatus, AppSettings.GMAIL_CLIENT_SECRET,
                        "Client secret stored", "No client secret stored");
            }
        });
        clearGmailSecret.setOnAction(e -> Thread.ofVirtual().name("gmail-secret-clear").start(() -> {
            try {
                ctx.secrets().remove(AppSettings.GMAIL_CLIENT_SECRET);
                Platform.runLater(() -> {
                    gmailClientSecret.clear();
                    addActivity("gmail · OAuth client secret removed");
                    refreshSecretStatus(gmailSecretStatus, AppSettings.GMAIL_CLIENT_SECRET,
                            "Client secret stored", "No client secret stored");
                });
            } catch (Exception ex) {
                Platform.runLater(() -> DialogApprovals.error(
                        "Cannot remove the Gmail client secret", ex));
            }
        }));

        HBox gmailSecretRow = new HBox(8, gmailSecretStatus, clearGmailSecret);
        gmailSecretRow.setAlignment(Pos.CENTER_LEFT);

        settingsBox.getChildren().addAll(
                section("Ollama"),
                field("Base URL", ollamaUrl),
                field("Default local model", defaultModel),
                field("Unload idle models after (minutes)", idle),
                hint("Changes to the Ollama URL apply after restart."),
                section("Agents"),
                field("Default step limit", maxSteps),
                autoApprove,
                section("Sandbox"),
                field("Isolation", sandbox),
                hint("auto = bubblewrap, then Podman, then a clearly marked local fallback."),
                section("Connectors"),
                field("Google OAuth client ID", gmailClientId),
                field("Google OAuth client secret", gmailClientSecret),
                gmailSecretRow,
                hint("Use a Desktop OAuth client from Google Cloud with the Gmail API enabled. "
                        + "The client secret is stored via libsecret or the encrypted fallback, never in SQLite. "
                        + "Leave it blank to keep the stored value."));
        remoteProviderSection(settingsBox, "Remote models · NVIDIA NIM",
                AppSettings.NVIDIA_KEY, AppSettings.NVIDIA_BASE_URL, ctx.settings().nvidiaBaseUrl(),
                "nvapi-", "nvidia:meta/llama-3.1-8b-instruct", "build.nvidia.com",
                "nvidia", "NVIDIA NIM", remoteSaveActions);
        remoteProviderSection(settingsBox, "Remote models · Google Gemini",
                AppSettings.GOOGLE_KEY, AppSettings.GOOGLE_BASE_URL, ctx.settings().googleBaseUrl(),
                "AIza-", "google:gemini-3.8-flash", "aistudio.google.com",
                "google", "Google Gemini", remoteSaveActions);
        settingsBox.getChildren().addAll(
                section("Studio"),
                field("Secret backend", new Label(ctx.secrets().backend())),
                hint("Data folder: " + ctx.paths().root()),
                actionRow());
        settingsBox.setPadding(new Insets(4, 2, 10, 2));

        for (Node child : settingsBox.getChildren()) {
            if (child instanceof HBox row && row.getChildren().stream()
                    .anyMatch(n -> n instanceof Button b && "Save settings".equals(b.getText()))) {
                Button save = (Button) row.getChildren().stream()
                        .filter(n -> n instanceof Button b && "Save settings".equals(b.getText()))
                        .findFirst().orElseThrow();
                save.setOnAction(e -> {
                    try {
                        ctx.settings().setOllamaUrl(ollamaUrl.getText().trim());
                        ctx.settings().setDefaultModel(defaultModel.getText().trim());
                        ctx.settings().setIdleUnloadMinutes(idle.getValue());
                        ctx.settings().setDefaultMaxSteps(maxSteps.getValue());
                        ctx.settings().setSandboxKind(sandbox.getValue());
                        ctx.settings().setAutoApproveDefault(autoApprove.isSelected());
                        ctx.settings().setGmailClientId(gmailClientId.getText().trim());
                        remoteSaveActions.forEach(Runnable::run);
                        addActivity("settings saved");
                        if (bot != null) {
                            ctx.memory().append(bot, MemoryEntry.ok("settings", "studio", "settings updated", "continue"));
                        }
                        DialogApprovals.info("Settings saved", "Ollama, agent, sandbox and connector settings were saved. "
                                + "Remote API keys are stored in the secret store, never in SQLite.");
                    } catch (Exception ex) {
                        addActivity("settings save failed: " + ex.getMessage());
                        DialogApprovals.error("Cannot save settings", ex);
                    }
                });
            }
        }
    }

    /**
     * One "remote provider" settings section (NVIDIA, Google, …): API-key
     * password field, base URL, test/clear buttons. Keys go to the secret
     * store on save; blank keeps the stored key.
     */
    private void remoteProviderSection(VBox box, String title, String secretKey, String baseUrlKey,
                                       String baseUrl, String keyPrefix, String exampleSpec, String keySite,
                                       String vendorId, String vendorLabel,
                                       java.util.List<Runnable> saveActions) {
        PasswordField keyField = new PasswordField();
        keyField.setPromptText(keyPrefix + "… — leave blank to keep the stored key");
        TextField urlField = new TextField(baseUrl);
        Button test = Ui.button("Test key & list models", "ghost-button");
        Button clear = Ui.button("Clear key", "ghost-button");
        Label status = Ui.label("checking…", "dim");
        HBox buttons = new HBox(8, test, clear);
        buttons.setAlignment(Pos.CENTER_LEFT);
        buttons.setPadding(new Insets(4, 0, 0, 0));
        box.getChildren().addAll(
                section(title),
                field("API key", keyField),
                field("Base URL", urlField),
                buttons,
                status,
                hint("Get a free key (starts with " + keyPrefix + ") at " + keySite + ". Then use a bot model "
                        + "or fallback entry like " + exampleSpec + ". The key is stored via libsecret or the "
                        + "encrypted fallback — never in SQLite."));

        // Refresh the stored-key status indicator (secret-tool can block up to
        // its timeout, so the read must stay off the JavaFX thread).
        Runnable refreshStatus = () -> refreshSecretStatus(status, secretKey, "Key stored", "No key stored");
        refreshStatus.run();

        saveActions.add(() -> {
            ctx.settings().raw().put(baseUrlKey, urlField.getText().trim());
            String key = keyField.getText();
            if (key != null && !key.isBlank()) {
                String trimmed = key.trim();
                Thread.ofVirtual().name("secret-save").start(() -> {
                    try {
                        ctx.secrets().put(secretKey, trimmed);
                        Platform.runLater(() -> {
                            addActivity(vendorId + " · API key saved (" + ctx.secrets().backend() + ")");
                            keyField.clear();
                            refreshStatus.run();
                        });
                    } catch (Exception ex) {
                        Platform.runLater(() -> DialogApprovals.error(
                                "Cannot store the " + vendorLabel + " key", ex));
                    }
                });
            } else {
                // Blank means keep existing; just refresh status
                refreshStatus.run();
            }
        });

        test.setOnAction(e -> {
            test.setDisable(true);
            String typed = keyField.getText() == null ? "" : keyField.getText().trim();
            String base = urlField.getText().trim();
            Thread.ofVirtual().name("secret-test").start(() -> {
                String stored;
                try {
                    stored = ctx.secrets().get(secretKey).orElse("");
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        addActivity(vendorId + " · cannot read stored key: " + ex.getMessage());
                        test.setDisable(false);
                    });
                    return;
                }
                final String key = typed.isBlank() ? stored.trim() : typed;
                if (key.isBlank()) {
                    Platform.runLater(() -> {
                        addActivity(vendorId + " · no key entered or stored yet");
                        test.setDisable(false);
                    });
                    return;
                }
                try {
                    var provider = new OpenAiCompatibleProvider(base, vendorId + "/test", () -> key, vendorId, vendorLabel);
                    var models = provider.listModels();
                    String sample = models.isEmpty() ? "-" : String.join(", ", models.subList(0, Math.min(3, models.size())));
                    Platform.runLater(() -> {
                        addActivity(vendorId + " · key OK — " + models.size() + " models available, e.g. " + sample);
                        refreshStatus.run();
                        test.setDisable(false);
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        addActivity(vendorId + " · test failed: " + ex.getMessage());
                        DialogApprovals.error(vendorLabel + " key test failed", ex);
                        test.setDisable(false);
                    });
                }
            });
        });
        clear.setOnAction(e -> Thread.ofVirtual().name("secret-clear").start(() -> {
            try {
                ctx.secrets().remove(secretKey);
                Platform.runLater(() -> {
                    keyField.clear();
                    addActivity(vendorId + " · API key removed");
                    refreshStatus.run();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> DialogApprovals.error(
                        "Cannot remove the " + vendorLabel + " key", ex));
            }
        }));
    }

    /**
     * Reads a secret off the JavaFX thread and shows whether it is present in
     * the configured secret store. Never displays the value itself.
     */
    private void refreshSecretStatus(Label status, String secretKey, String presentText, String absentText) {
        Thread.ofVirtual().name("secret-status").start(() -> {
            String text;
            String style;
            try {
                boolean present = ctx.secrets().get(secretKey).isPresent();
                text = present ? presentText + " · " + ctx.secrets().backend() : absentText;
                style = present ? "-fx-text-fill: #4ade80; -fx-font-size: 11px;"
                        : "-fx-text-fill: #94a3b8; -fx-font-size: 11px;";
            } catch (Exception ex) {
                text = "Secret store unavailable";
                style = "-fx-text-fill: #f87171; -fx-font-size: 11px;";
            }
            final String finalText = text;
            final String finalStyle = style;
            Platform.runLater(() -> {
                status.setText(finalText);
                status.setStyle(finalStyle);
            });
        });
    }

    private HBox actionRow() {
        Button save = Ui.button("Save settings", "primary-button");
        Button openData = Ui.button("Open data folder", "ghost-button");
        openData.setOnAction(e -> openInDesktop(ctx.paths().root().toFile()));
        HBox row = new HBox(8, save, openData);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(10, 0, 0, 0));
        return row;
    }

    private Node section(String title) {
        Label label = Ui.label(title.toUpperCase(), "section-title");
        VBox box = new VBox(label);
        box.setPadding(new Insets(10, 0, 0, 0));
        return box;
    }

    private Node field(String title, Node control) {
        Label label = Ui.label(title, "dim");
        VBox box = new VBox(4, label, control);
        if (control instanceof javafx.scene.layout.Region region) region.setMaxWidth(Double.MAX_VALUE);
        return box;
    }

    private Node hint(String text) {
        Label label = Ui.label(text, "dim");
        label.setWrapText(true);
        label.setStyle("-fx-font-size: 10px;");
        return label;
    }

    private boolean isCurrent(String model) {
        return bot != null && bot.model().endsWith(":" + model);
    }

    private static String fitClass(FitLevel level) {
        return switch (level) {
            case FITS -> "fit-fits";
            case TIGHT -> "fit-tight";
            case TOO_BIG -> "fit-too-big";
        };
    }

    private static Node scroll(VBox content) {
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        content.setPadding(new Insets(4, 2, 4, 2));
        return scroll;
    }
}
