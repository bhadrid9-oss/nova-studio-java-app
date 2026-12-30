package app.novastudio.ui;

import app.novastudio.bots.AgentListener;
import app.novastudio.bots.Bot;
import app.novastudio.bots.HistoryCompactor;
import app.novastudio.models.ChatMessage;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/** Chat surface for one bot: history, streaming answer, agent steps and tools. */
public final class ChatView {
    private final AppContext ctx;
    private final BorderPane root = new BorderPane();
    private final VBox messages = new VBox(4);
    private final ScrollPane scroll = new ScrollPane(messages);
    private final TextArea input = new TextArea();
    private final Button send = Ui.button("Send", "primary-button");
    private final Button stop = Ui.button("Stop", "danger-button");
    private final ToggleButton agentMode = new ToggleButton("Agent");
    private final ToggleButton chatMode = new ToggleButton("Chat");
    private final Label headerName = Ui.label("Nova Studio", "title");
    private final Label headerRole = Ui.label("", "subtitle");
    private final Label modelChip = Ui.label("", "badge", "badge-accent");
    private final Label status = Ui.label("idle", "subtitle");
    private final VBox welcome = new VBox(14);

    private Bot bot;
    private boolean busy;
    private Consumer<String> activitySink = event -> {};
    private Runnable onNewBot = () -> {};
    private Runnable onBotChanged = () -> {};
    private VBox streamingBubble;
    private Label streamingLabel;
    private Label streamingRole;
    private VBox lastToolCard;
    private TextArea lastToolOutput;
    private Label lastToolState;

    private final AgentListener listener = new AgentListener() {
        @Override public void onStatus(String value) { fx(() -> { status.setText(value); busy(true); }); activity("status · " + value); }
        @Override public void onToken(String token) { fx(() -> appendStreaming(token)); }
        @Override public void onThinking(String token) { /* kept out of the chat; visible in Activity */ }
        @Override public void onAssistant(String text) { fx(() -> addAssistant(text)); activity("assistant replied"); }
        @Override public void onToolCall(String tool, com.fasterxml.jackson.databind.JsonNode args) {
            fx(() -> addToolCard(tool, args));
            activity("tool · " + tool);
        }
        @Override public void onToolResult(String tool, boolean ok, String output) {
            fx(() -> finishToolCard(ok, output));
            activity((ok ? "done · " : "failed · ") + tool);
        }
        @Override public void onSwitch(String message) { fx(() -> { status.setText(message); }); activity(message); }
        @Override public void onStep(int step, int maxSteps) { fx(() -> status.setText("step " + step + " of " + maxSteps)); }
        @Override public void onDone(String reason) { fx(() -> done(reason)); }
        @Override public void onError(String message) { fx(() -> { addError(message); done("error"); }); activity("error · " + message); }
    };

    public ChatView(AppContext ctx) {
        this.ctx = ctx;
        root.getStyleClass().add("chat-pane");
        root.setTop(buildHeader());
        root.setCenter(buildBody());
        root.setBottom(buildComposer());
        buildWelcome();
        showWelcome();
    }

    public Region root() { return root; }

    public void setActivitySink(Consumer<String> sink) { if (sink != null) this.activitySink = sink; }
    public void setOnNewBot(Runnable action) { if (action != null) this.onNewBot = action; }
    public void setOnBotChanged(Runnable action) { if (action != null) this.onBotChanged = action; }
    public Bot currentBot() { return bot; }
    public void focusComposer() { input.requestFocus(); }

    public void selectBot(Bot next) {
        this.bot = next;
        messages.getChildren().clear();
        streamingBubble = null;
        streamingLabel = null;
        lastToolCard = null;
        if (next == null) { showWelcome(); return; }
        headerName.setText(next.name());
        headerRole.setText(next.role() == null || next.role().isBlank() ? "teammate" : next.role());
        modelChip.setText(next.shortModel());
        modelChip.setTooltip(Ui.tip("Model: " + next.model()
                + (next.fallbackChain().isEmpty() ? "" : "\nFallback: " + String.join(" → ", next.fallbackChain()))));
        status.setText("idle");
        busy(false);
        List<ChatMessage> history = ctx.bots().recentMessages(next.id(), 40);
        if (history.isEmpty()) addSystemHint("Say hello, or switch to Agent mode and give " + next.name() + " a task.");
        else for (ChatMessage message : history) {
            if ("user".equals(message.role())) addUser(message.content());
            else addAssistant(message.content());
        }
        root.setCenter(buildBody());
        Platform.runLater(this::scrollToBottom);
    }

    public void refreshHeader() {
        if (bot == null) return;
        headerName.setText(bot.name());
        headerRole.setText(bot.role() == null || bot.role().isBlank() ? "teammate" : bot.role());
        modelChip.setText(bot.shortModel());
    }

    // ------------------------------------------------------------------ header

    private Node buildHeader() {
        HBox bar = new HBox(12);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(14, 20, 14, 20));
        bar.setStyle("-fx-border-color: transparent transparent #1E2431 transparent; -fx-border-width: 0 0 1 0;");

        VBox names = new VBox(2, headerName, headerRole);
        modelChip.setMaxHeight(Region.USE_PREF_SIZE);

        ToggleGroup mode = new ToggleGroup();
        agentMode.setToggleGroup(mode);
        chatMode.setToggleGroup(mode);
        agentMode.getStyleClass().add("chip");
        chatMode.getStyleClass().add("chip");
        agentMode.setSelected(true);
        agentMode.setTooltip(Ui.tip("Agent mode: reads the charter, calls tools, logs to memory.md."));
        chatMode.setTooltip(Ui.tip("Chat mode: a fast answer with no tools."));
        agentMode.setOnAction(e -> { if (!agentMode.isSelected()) agentMode.setSelected(true); });
        chatMode.setOnAction(e -> { if (!chatMode.isSelected()) chatMode.setSelected(true); });
        HBox modes = new HBox(4, agentMode, chatMode);

        stop.getStyleClass().add("ghost-button");
        stop.setDisable(true);
        stop.setOnAction(e -> ctx.assistant().stop(bot == null ? "" : bot.id()));

        Button clear = Ui.button("Clear", "ghost-button");
        clear.setOnAction(e -> clearChat());

        bar.getChildren().addAll(new VBox(2, names, modes), modelChip, Ui.spacer(), status, stop, clear);
        return bar;
    }

    private Node buildBody() {
        if (!messages.getStyleClass().contains("messages-box")) messages.getStyleClass().add("messages-box");
        messages.setFillWidth(true);
        if (!scroll.getStyleClass().contains("messages-scroll")) scroll.getStyleClass().add("messages-scroll");
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        return scroll;
    }

    private Node buildComposer() {
        VBox composer = new VBox(8);
        composer.getStyleClass().add("composer");
        input.getStyleClass().add("composer-input");
        input.setPromptText("Message your teammate…  (Enter to send, Shift+Enter for a new line)");
        input.setWrapText(true);
        input.setPrefRowCount(2);
        input.setMaxHeight(140);
        input.setEditable(true);
        input.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER && !event.isShiftDown()) {
                event.consume();
                send();
            }
        });
        HBox.setHgrow(input, Priority.ALWAYS);
        send.setOnAction(e -> send());
        HBox row = new HBox(10, input, new VBox(send));
        row.setAlignment(Pos.BOTTOM_RIGHT);
        Label hint = Ui.label("Agent mode runs inside this bot's sandbox. Risky actions ask first.",
                "dim");
        hint.setStyle("-fx-font-size: 10px;");
        composer.getChildren().addAll(row, hint);
        return composer;
    }

    // ------------------------------------------------------------------ actions

    private void send() {
        if (bot == null) return;
        String text = input.getText() == null ? "" : input.getText().trim();
        if (text.isEmpty()) return;
        if (busy) { DialogApprovals.info("Still working", "Press Stop before sending another message."); return; }
        input.clear();
        addUser(text);
        busy(true);
        status.setText(agentMode.isSelected() ? "starting agent…" : "thinking…");
        if (agentMode.isSelected()) ctx.assistant().startAgent(bot, text, listener);
        else ctx.assistant().startPlainChat(bot, text, listener);
    }

    private void clearChat() {
        if (bot == null) return;
        if (!DialogApprovals.confirm("Clear chat?", "Removes the chat history for " + bot.name()
                + ". memory.md and workspace files are kept.")) return;
        ctx.bots().clearMessages(bot.id());
        messages.getChildren().clear();
        addSystemHint("Chat cleared. memory.md is still the source of truth.");
    }

    private void busy(boolean working) {
        this.busy = working;
        send.setDisable(working);
        stop.setDisable(!working);
        input.setDisable(false);
    }

    private void done(String reason) {
        busy(false);
        flushStreaming();
        status.setText(switch (reason == null ? "" : reason) {
            case "finished" -> "finished";
            case "stopped" -> "stopped";
            case "error" -> "error";
            default -> "idle";
        });
        onBotChanged.run();
        Platform.runLater(this::scrollToBottom);
    }

    // ------------------------------------------------------------------ messages

    private void addUser(String text) {
        messages.getChildren().add(messageRow("You", text, true, null));
        scrollToBottom();
    }

    private void addAssistant(String text) {
        flushStreaming();
        messages.getChildren().add(messageRow(bot == null ? "Nova" : bot.name(), text, false, null));
        scrollToBottom();
    }

    private void addSystemHint(String text) {
        Label hint = Ui.label(text, "muted");
        hint.setWrapText(true);
        hint.setPadding(new Insets(6, 8, 14, 8));
        messages.getChildren().add(hint);
        scrollToBottom();
    }

    private void addError(String text) {
        flushStreaming();
        messages.getChildren().add(messageRow("Error", text == null ? "Unknown error" : text, false, "bubble-error"));
        scrollToBottom();
    }

    private void appendStreaming(String token) {
        if (token == null || token.isEmpty()) return;
        if (streamingBubble == null) {
            streamingRole = Ui.label(bot == null ? "NOVA" : bot.name().toUpperCase(), "role-label");
            streamingLabel = new Label("");
            streamingLabel.setWrapText(true);
            streamingLabel.getStyleClass().add("message-text");
            streamingBubble = new VBox(6, streamingRole, streamingLabel);
            streamingBubble.getStyleClass().addAll("bubble", "bubble-assistant");
            streamingBubble.setMaxWidth(720);
            Label avatar = Ui.label(app.novastudio.util.Strings.initials(bot == null ? "Nova" : bot.name()), "label");
            avatar.getStyleClass().add("avatar-sm");
            avatar.setStyle("-fx-background-color: " + accentFor(bot == null ? "nova" : bot.name()) + ";");
            HBox row = new HBox(10, avatar, streamingBubble);
            row.getStyleClass().add("msg-row");
            row.setAlignment(Pos.TOP_LEFT);
            messages.getChildren().add(row);
            status.setText("answering…");
        }
        streamingLabel.setText(streamingLabel.getText() + token);
        scrollToBottom();
    }

    private void flushStreaming() {
        if (streamingBubble != null) {
            String text = streamingLabel.getText();
            streamingLabel.setText("");
            Node rendered = Markdown.render(text);
            streamingBubble.getChildren().setAll(streamingRole, rendered);
        }
        streamingBubble = null;
        streamingLabel = null;
        streamingRole = null;
    }

    private HBox messageRow(String role, String text, boolean user, String extraClass) {
        Label body = new Label(text == null ? "" : text);
        body.setWrapText(true);
        body.getStyleClass().add("message-text");
        return messageRow(role, text, user, extraClass, body);
    }

    private HBox messageRow(String role, String text, boolean user, String extraClass, Node body) {
        VBox bubble = new VBox(6);
        bubble.getStyleClass().addAll("bubble", user ? "bubble-user" : "bubble-assistant");
        if (extraClass != null) bubble.getStyleClass().add(extraClass);
        Label roleLabel = Ui.label(user ? "YOU" : role.toUpperCase(), "role-label");
        bubble.getChildren().addAll(roleLabel, body);
        bubble.setMaxWidth(720);

        Label avatar = Ui.label(user ? "Y" : app.novastudio.util.Strings.initials(role), "label");
        avatar.getStyleClass().add("avatar-sm");
        avatar.setStyle("-fx-background-color: " + (user ? "#5EEAD4" : accentFor(role)) + ";");
        avatar.setMinWidth(26);
        avatar.setMinHeight(26);

        HBox row = new HBox(10, avatar, bubble);
        row.getStyleClass().add("msg-row");
        row.setAlignment(user ? Pos.TOP_RIGHT : Pos.TOP_LEFT);
        if (user) row.getChildren().setAll(bubble, avatar);
        return row;
    }

    private void addToolCard(String tool, com.fasterxml.jackson.databind.JsonNode args) {
        flushStreaming();
        Label name = Ui.label(tool, "tool-name");
        lastToolState = Ui.label("running…", "badge", "badge-warn");
        Label argsLabel = Ui.label(truncate(args == null ? "{}" : args.toString(), 600), "dim");
        argsLabel.setStyle("-fx-font-family: 'JetBrains Mono'; -fx-font-size: 10px;");
        HBox title = new HBox(8, name, Ui.spacer(), lastToolState);
        title.setAlignment(Pos.CENTER_LEFT);
        title.getStyleClass().add("title-region");

        lastToolOutput = new TextArea("Waiting for output…");
        lastToolOutput.getStyleClass().add("tool-output");
        lastToolOutput.setEditable(false);
        lastToolOutput.setWrapText(false);
        lastToolOutput.setPrefRowCount(3);
        lastToolOutput.setVisible(false);
        lastToolOutput.setManaged(false);
        VBox body = new VBox(6, argsLabel, lastToolOutput);
        body.getStyleClass().add("tool-body");

        lastToolCard = new VBox(title, body);
        lastToolCard.getStyleClass().add("tool-card");
        lastToolCard.setOnMouseClicked(e -> {
            if (lastToolOutput == null) return;
            lastToolOutput.setVisible(!lastToolOutput.isVisible());
            lastToolOutput.setManaged(lastToolOutput.isVisible());
        });
        messages.getChildren().add(lastToolCard);
        scrollToBottom();
    }

    private void finishToolCard(boolean ok, String output) {
        if (lastToolCard == null) return;
        if (lastToolState != null) {
            lastToolState.setText(ok ? "ok" : "failed");
            lastToolState.getStyleClass().removeAll("badge-warn", "badge-success", "badge-danger");
            lastToolState.getStyleClass().add(ok ? "badge-success" : "badge-danger");
        }
        if (lastToolOutput != null) {
            lastToolOutput.setText(output == null || output.isBlank() ? "(no output)" : truncate(output, 12_000));
            lastToolOutput.setPrefRowCount(Math.min(14, Math.max(2, countLines(output))));
        }
//        lastToolCard = null;
        scrollToBottom();
    }

    private void buildWelcome() {
        welcome.getStyleClass().add("hero");
        welcome.setMaxWidth(660);
        Label title = Ui.label("A studio for local AI teammates", "title");
        title.setStyle("-fx-font-size: 26px;");
        Label subtitle = Ui.label("Each teammate has a charter, an isolated workspace, an append-only memory, "
                + "and its own model. Nothing leaves this machine unless you add a remote provider.", "muted");
        subtitle.setWrapText(true);
        Button create = Ui.button("Create your first bot", "primary-button");
        create.setOnAction(e -> onNewBot.run());
        Label steps = Ui.label("1. Make a bot    2. Give it a mission    3. Choose a model that fits your RAM", "dim");
        steps.setWrapText(true);
        welcome.getChildren().addAll(title, subtitle, steps, create);
        welcome.setAlignment(Pos.CENTER_LEFT);
    }

    private void showWelcome() {
        StackPaneHolder holder = new StackPaneHolder(welcome);
        root.setCenter(holder);
        if (bot == null) {
            headerName.setText("Nova Studio");
            headerRole.setText("local-first AI teammates");
            modelChip.setText("");
            status.setText("no bot selected");
            busy(false);
        }
    }

    private void scrollToBottom() {
        Platform.runLater(() -> scroll.setVvalue(1.0));
    }

    private void fx(Runnable action) { Platform.runLater(action); }

    private void activity(String event) {
        if (event == null || event.isBlank()) return;
        activitySink.accept(app.novastudio.util.Strings.stamp(Instant.now()).substring(11) + "  " + event);
    }

    private static String accentFor(String role) {
        int index = Math.abs((role == null ? "nova" : role).hashCode()) % 4;
        return switch (index) {
            case 0 -> "#8B7CFF";
            case 1 -> "#5EEAD4";
            case 2 -> "#FBBF24";
            default -> "#F472B6";
        };
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }

    private static int countLines(String value) {
        if (value == null) return 1;
        return (int) value.lines().count();
    }

    /** Simple centered wrapper so the welcome card sits in the middle of the pane. */
    private static final class StackPaneHolder extends javafx.scene.layout.StackPane {
        StackPaneHolder(Node content) {
            getChildren().add(content);
            setPadding(new Insets(30));
            setAlignment(Pos.CENTER);
            getStyleClass().add("chat-pane");
        }
    }
}
