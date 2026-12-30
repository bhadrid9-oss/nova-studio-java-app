package app.novastudio.ui;

import app.novastudio.bots.AssistantService;
import app.novastudio.bots.Bot;
import app.novastudio.util.Strings;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Assembles the shell and owns all cross-view actions. */
public final class MainWindow {
    private final AppContext ctx;
    private final Stage stage;
    private final StackPane root = new StackPane();
    private final BorderPane layout = new BorderPane();

    private final TopBar topBar;
    private final Sidebar sidebar;
    private final ChatView chat;
    private final RightPanel right;
    private final Toasts toasts;
    private final CommandPalette palette;

    private Bot current;
    private boolean selectingBot;
    private StackPane welcomeOverlay;

    public MainWindow(AppContext ctx, Stage stage) {
        this.ctx = ctx;
        this.stage = stage;

        ctx.setApprovals(new DialogApprovals());

        topBar = new TopBar(ctx);
        sidebar = new Sidebar(ctx);
        chat = new ChatView(ctx);
        right = new RightPanel(ctx);
        toasts = new Toasts(root);
        palette = new CommandPalette(root);

        layout.getStyleClass().add("app-root");
        layout.setTop(topBar.root());
        layout.setLeft(sidebar.root());
        layout.setCenter(chat.root());
        layout.setRight(right.root());
        root.getChildren().add(layout);

        wire();
        installShortcuts();
    }

    public StackPane root() { return root; }

    public void afterShow() {
        String last = ctx.settings().lastBot();
        List<Bot> bots = ctx.bots().list();
        Bot selected = null;
        if (last != null && !last.isBlank()) {
            selected = bots.stream().filter(b -> b.id().equals(last)).findFirst().orElse(null);
        }
        if (selected == null && !bots.isEmpty()) selected = bots.getFirst();
        if (selected != null) selectBot(selected, false);
        else refreshBots(null);
        rebuildPalette();
        if (!ctx.settings().welcomeShown() || bots.isEmpty()) showWelcome(bots.isEmpty());
        chat.focusComposer();
    }

    // ------------------------------------------------------------------ wiring

    private void wire() {
        sidebar.setOnSelect(bot -> selectBot(bot, true));
        sidebar.setOnNewBot(this::newBot);
        sidebar.setOnDelete(this::deleteBot);
        sidebar.setStatusSupplier(bot -> ctx.assistant().status(bot.id()));

        chat.setActivitySink(line -> right.addActivity(line));
        chat.setOnNewBot(this::newBot);
        chat.setOnBotChanged(() -> {
            right.refreshAll();
            sidebar.refreshStatus();
            rebuildPalette();
        });

        right.setOnBotUpdated(updated -> {
            current = updated;
            ctx.settings().setLastBot(updated.id());
            chat.selectBot(updated);
            topBar.setContext(updated.name() + " · " + updated.shortModel());
            sidebar.refresh(ctx.bots().list(), updated.id());
            rebuildPalette();
        });

        ctx.assistant().setStatusListener(change -> Platform.runLater(() -> {
            sidebar.refreshStatus();
            if (current != null && current.id().equals(change.botId())) {
                chat.refreshHeader();
            }
        }));

        topBar.setOnToggleTheme(() -> {
            if (root.getScene() != null) Ui.toggleTheme(root.getScene(), ctx.settings());
            rebuildPalette();
        });
        topBar.setOnPalette(palette::show);
    }

    private void installShortcuts() {
        root.sceneProperty().addListener((obs, old, scene) -> {
            if (scene == null) return;
            scene.getAccelerators().put(new KeyCodeCombination(KeyCode.K, KeyCombination.SHORTCUT_DOWN),
                    palette::show);
            scene.setOnKeyPressed(event -> {
                if (event.getCode() == KeyCode.ESCAPE && palette.isOpen()) palette.close();
            });
        });
    }

    private void selectBot(Bot bot, boolean persist) {
        if (bot == null || selectingBot) return;
        // refreshBots() re-selects the item in the sidebar, which fires the
        // selection listener again; the guard breaks that recursion.
        selectingBot = true;
        try {
            current = bot;
            if (persist) ctx.settings().setLastBot(bot.id());
            chat.selectBot(bot);
            right.setBot(bot);
            topBar.setContext(bot.name() + " · " + bot.shortModel());
            refreshBots(bot.id());
            rebuildPalette();
        } finally {
            selectingBot = false;
        }
    }

    private void refreshBots(String selectId) {
        sidebar.refresh(ctx.bots().list(), selectId);
    }

    // ------------------------------------------------------------------ actions

    private void newBot() {
        NewBotDialog.showAsync(ctx, result -> {
            String slug = ctx.bots().uniqueSlug(Strings.slugify(result.name()), null);
            String model = result.model() == null || result.model().isBlank()
                    ? ctx.settings().defaultModel() : result.model().trim();
            if (!model.contains(":")) model = "ollama:" + model;
            Bot bot = Bot.create(result.name(), result.role(),
                    pickColor(ctx.bots().list().size()), model);
            bot = bot.withSlug(slug);
            ctx.bots().save(bot);
            ctx.workspaces().ensure(bot);
            ctx.workspaces().writeAgents(bot, BotWorkspaceDefault(bot, result.role()));
            ctx.workspaces().writeConfig(bot);
            ctx.memory().append(bot, app.novastudio.memory.MemoryEntry.ok(
                    "bot created", "agents.md", "model " + bot.model(), "say hello"));
            refreshBots(bot.id());
            selectBot(bot, true);
            toasts.success(bot.name() + " is ready");
        });
    }

    private static String BotWorkspaceDefault(Bot bot, String role) {
        return app.novastudio.bots.BotWorkspace.defaultAgents(bot);
    }

    private void deleteBot(Bot bot) {
        if (bot == null) return;
        if (!DialogApprovals.confirm("Archive " + bot.name() + "?",
                "The bot is removed from the roster and its workspace folder is moved to trash/ inside the data folder. "
                        + "You can restore it manually.")) return;
        ctx.assistant().stop(bot.id());
        ctx.sandboxes().closeFor(bot.id());
        ctx.workspaces().archive(bot);
        ctx.bots().delete(bot.id());
        if (current != null && current.id().equals(bot.id())) current = null;
        List<Bot> remaining = ctx.bots().list();
        refreshBots(null);
        if (remaining.isEmpty()) {
            chat.selectBot(null);
            right.setBot(null);
            topBar.setContext("Studio");
        } else {
            selectBot(remaining.getFirst(), true);
        }
        toasts.show("Archived " + bot.name());
        rebuildPalette();
    }

    private void rebuildPalette() {
        List<CommandPalette.Command> commands = new ArrayList<>();
        commands.add(new CommandPalette.Command("New teammate…", "create a bot", this::newBot));
        commands.add(new CommandPalette.Command("Focus chat input", "type right away", chat::focusComposer));
        commands.add(new CommandPalette.Command("Toggle theme", ctx.settings().darkTheme() ? "switch to light" : "switch to dark",
                () -> { if (root.getScene() != null) Ui.toggleTheme(root.getScene(), ctx.settings()); }));
        if (current != null) {
            commands.add(new CommandPalette.Command("Stop " + current.name(), "interrupt the running agent",
                    () -> ctx.assistant().stop(current.id())));
            commands.add(new CommandPalette.Command("Open memory for " + current.name(), "right panel",
                    () -> { right.setBot(current); right.focusTab(1); }));
            commands.add(new CommandPalette.Command("Open workspace files", "right panel",
                    () -> { right.setBot(current); right.focusTab(2); }));
            commands.add(new CommandPalette.Command("Open connectors", "right panel",
                    () -> { right.setBot(current); right.focusTab(4); }));
        }
        commands.add(new CommandPalette.Command("Open setup", "settings", () -> right.focusTab(5)));
        commands.add(new CommandPalette.Command("Refresh models", "re-scan Ollama", () -> right.focusTab(3)));
        commands.add(new CommandPalette.Command("About Nova Studio", "local-first, original UI",
                () -> DialogApprovals.info("About Nova Studio",
                        "Nova Studio 0.1.0\nLocal-first AI teammates with per-bot sandboxes.\n"
                                + "Models: Ollama (local) or any OpenAI-compatible endpoint.\n"
                                + "Data folder: " + ctx.paths().root())));
        for (Bot bot : ctx.bots().list()) {
            commands.add(new CommandPalette.Command("Switch to " + bot.name(), bot.shortModel(),
                    () -> selectBot(bot, true)));
        }
        palette.setCommands(commands);
    }

    // ------------------------------------------------------------------ welcome

    private void showWelcome(boolean noBots) {
        welcomeOverlay = new StackPane();
        welcomeOverlay.getStyleClass().add("welcome-overlay");
        VBox card = new VBox(12);
        card.getStyleClass().add("hero");
        card.setMaxWidth(560);
        card.setPadding(new Insets(26));
        Label title = Ui.label("Welcome to Nova Studio", "title");
        title.setStyle("-fx-font-size: 24px;");
        Label body = Ui.label("Every teammate gets a private workspace, an append-only memory.md and a charter "
                + "in agents.md. Models run locally through Ollama; nothing leaves this machine unless you configure "
                + "a remote provider.", "muted");
        body.setWrapText(true);
        Label ollamaLine = Ui.label("Ollama: checking…", "dim");
        Thread.ofVirtual().start(() -> {
            boolean up = ctx.ollama().reachable();
            String text = up
                    ? "Ollama is running at " + ctx.settings().normalizedOllamaUrl() + ". Pick an installed model, or pull one."
                    : "Ollama is not running. Install it from https://ollama.com, run `ollama serve`, then pull a small model "
                      + "such as `ollama pull llama3.2:3b`. Nova Studio will work as soon as it answers.";
            Platform.runLater(() -> ollamaLine.setText(text));
        });
        Button start = Ui.button(noBots ? "Create your first teammate" : "Got it", "primary-button");
        start.setOnAction(e -> {
            ctx.settings().setWelcomeShown(true);
            if (welcomeOverlay != null) {
                root.getChildren().remove(welcomeOverlay);
                welcomeOverlay = null;
            }
            if (noBots) newBot();
        });
        card.getChildren().addAll(title, body, ollamaLine, start);
        StackPane.setAlignment(card, Pos.CENTER);
        welcomeOverlay.getChildren().add(card);
        welcomeOverlay.setOnMouseClicked(e -> { if (e.getTarget() == welcomeOverlay) start.fire(); });
        root.getChildren().add(welcomeOverlay);
    }

    private static String pickColor(int index) {
        String[] palette = {"#8B7CFF", "#5EEAD4", "#FBBF24", "#F472B6", "#4ADE80", "#60A5FA"};
        return palette[Math.abs(index) % palette.length];
    }
}
